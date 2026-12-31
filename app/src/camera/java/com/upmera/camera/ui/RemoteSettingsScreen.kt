package com.upmera.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.upmera.camera.formatDelay
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.AppState
import com.upmera.camera.remote.CameraAction
import com.upmera.camera.remote.DEFAULT_MAPPING
import com.upmera.camera.remote.PHONE_PROFILE
import com.upmera.camera.remote.Trigger
import com.upmera.camera.remote.profileDisplayName

private val CardColor = Color(0xFF1C1F26)
private val Dim = Color.White.copy(alpha = 0.6f)

@Composable
fun RemoteSettingsScreen(state: AppState, onBack: () -> Unit) {
    val profiles by state.store.profiles.collectAsState()
    val profile = state.profileKey
    val mapping = profiles[profile] ?: DEFAULT_MAPPING
    val isCustom = profile in profiles

    Surface(Modifier.fillMaxSize(), color = Color(0xFF0E1015)) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로", tint = Color.White)
                }
                Text("이어폰 버튼 설정", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }

            Column(
                Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DeviceCard(state)

                Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("버튼 매칭", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (!isCustom) Text("기본값", color = Dim, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${profileDisplayName(profile)}에 적용돼요. 이어폰마다 따로 저장됩니다.",
                        color = Dim,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    mapping.entries.sortedBy { it.key.label }.forEach { (trigger, action) ->
                        MappingRow(
                            trigger = trigger,
                            action = action,
                            onChange = { state.store.set(profile, trigger, it) },
                            onRemove = { state.store.remove(profile, trigger) },
                        )
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = state::startLearning, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("새 버튼 등록하기")
                    }
                    if (isCustom) {
                        TextButton(onClick = { state.store.reset(profile) }, modifier = Modifier.fillMaxWidth()) {
                            Text("기본값으로 되돌리기")
                        }
                    }
                }

                RemoteDelayCard(state)

                BurstCard(state)

                val others = profiles.keys.filter { it != profile }
                if (others.isNotEmpty()) {
                    Card {
                        Text("저장된 다른 기기", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        others.sorted().forEach { other ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (other == PHONE_PROFILE) Icons.Filled.PhoneAndroid else Icons.Filled.Headphones,
                                    contentDescription = null,
                                    tint = Dim,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(profileDisplayName(other), color = Color.White)
                                    Text(
                                        profiles[other].orEmpty().entries
                                            .filter { it.value != CameraAction.NONE }
                                            .joinToString { "${it.key.label}→${it.value.label}" }
                                            .ifEmpty { "매칭 없음" },
                                        color = Dim,
                                        fontSize = 12.sp,
                                    )
                                }
                                IconButton(onClick = { state.store.reset(other) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "삭제", tint = Dim)
                                }
                            }
                        }
                    }
                }

                Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("디버그 모드", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(
                                "들어오는 버튼 신호의 실제 값(키 코드, 경로, 처리 결과)을 카메라 화면 오른쪽 아래에 보여줘요.",
                                color = Dim,
                                fontSize = 13.sp,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = state.debugMode, onCheckedChange = state::updateDebugMode)
                    }
                    if (state.debugMode) {
                        Spacer(Modifier.height(10.dp))
                        DebugLog(state, Modifier.fillMaxWidth(), maxWidth = 1000.dp, lines = 6)
                    }
                }

                UpdateCard(state.updater)

                HelpCard()
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (state.learning) {
        AlertDialog(
            onDismissRequest = state::cancelLearning,
            title = { Text("이어폰 버튼을 눌러보세요") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    CircularProgressIndicator(Modifier.padding(16.dp))
                    Text(
                        "탭, 두 번 탭, 볼륨 버튼 등 촬영에 쓰고 싶은 동작을 한 번 해주세요.",
                        color = Dim,
                    )
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = state::cancelLearning) { Text("취소") } },
        )
    }

    state.learned?.let { trigger ->
        LearnedDialog(
            trigger = trigger,
            current = mapping[trigger],
            onSave = state::saveLearned,
            onRetry = state::startLearning,
            onCancel = state::cancelLearning,
        )
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(CardColor, RoundedCornerShape(14.dp))
            .padding(16.dp),
    ) { content() }
}

@Composable
private fun DeviceCard(state: AppState) {
    val device = state.currentDevice
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (device != null) Icons.Filled.Headphones else Icons.Filled.PhoneAndroid,
                contentDescription = null,
                tint = if (device != null) Accent else Dim,
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(if (device != null) "연결된 이어폰" else "연결된 블루투스 이어폰 없음", color = Dim, fontSize = 12.sp)
                Text(device ?: "휴대폰 버튼 설정을 편집해요", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
        state.lastEvent?.let { event ->
            Spacer(Modifier.height(10.dp))
            Text(
                "마지막으로 받은 신호: ${event.trigger.label}",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun MappingRow(
    trigger: Trigger,
    action: CameraAction,
    onChange: (CameraAction) -> Unit,
    onRemove: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(trigger.label, color = Color.White, modifier = Modifier.weight(1f))
        Box {
            OutlinedButton(onClick = { open = true }) {
                Text(action.label, color = if (action == CameraAction.NONE) Dim else Accent, fontSize = 13.sp)
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = Dim)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                CameraAction.entries.forEach {
                    DropdownMenuItem(text = { Text(it.label) }, onClick = {
                        onChange(it)
                        open = false
                    })
                }
            }
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Filled.Close, contentDescription = "매칭 삭제", tint = Dim)
        }
    }
}

@Composable
private fun LearnedDialog(
    trigger: Trigger,
    current: CameraAction?,
    onSave: (CameraAction) -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    var selected by remember(trigger) { mutableStateOf(current ?: CameraAction.PHOTO) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("‘${trigger.label}’ 신호를 받았어요") },
        text = {
            Column {
                Text("이 버튼을 누르면 무엇을 할까요?", color = Dim)
                Spacer(Modifier.height(8.dp))
                CameraAction.entries.forEach { action ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = selected == action, onClick = { selected = action })
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == action, onClick = { selected = action })
                        Text(action.label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(selected) }) { Text("저장") } },
        dismissButton = { TextButton(onClick = onRetry) { Text("다시 누르기") } },
    )
}

@Composable
private fun HelpCard() {
    Card {
        Text("도움말", color = Color.White, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        HelpItem(
            "갤럭시 버즈",
            "1번 탭=재생/일시정지, 2번 탭=다음 곡, 3번 탭=이전 곡으로 들어와요. " +
                "Galaxy Wearable 앱에서 ‘길게 터치’를 볼륨 조절로 바꾸면 그 동작도 쓸 수 있어요. " +
                "노이즈 캔슬링 전환은 휴대폰으로 신호가 오지 않아 쓸 수 없어요.",
        )
        HelpItem(
            "샥즈",
            "멀티 버튼 1번/2번/3번 누름이 재생/다음 곡/이전 곡으로 들어와요. " +
                "볼륨 +/- 버튼도 등록할 수 있어요. 길게 누르기는 음성 비서로 가서 쓸 수 없어요.",
        )
        HelpItem(
            "반응이 없을 때",
            "음악 앱을 완전히 종료한 뒤 이 앱을 다시 열어보세요. " +
                "‘새 버튼 등록하기’에서 어떤 신호가 들어오는지 바로 확인할 수 있어요.",
        )
    }
}

@Composable
private fun HelpItem(title: String, body: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(title, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(body, color = Dim, fontSize = 13.sp, style = MaterialTheme.typography.bodySmall)
    }
}

private val DELAY_PRESETS_MS = listOf(0L, 1_000L, 2_000L, 3_000L, 5_000L, 10_000L)

/** Wait time after a remote button press, chosen from presets or typed in. */
@Composable
private fun RemoteDelayCard(state: AppState) {
    val focus = LocalFocusManager.current
    var input by remember(state.remoteDelayMs) { mutableStateOf(delayInputText(state.remoteDelayMs)) }
    val parsed = parseDelayInput(input)
    val error = input.isNotBlank() && parsed == null

    fun apply() {
        parsed?.let { state.updateRemoteDelay(it) }
        focus.clearFocus()
    }

    Card {
        Text("촬영 지연 시간", color = Color.White, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            "이어폰 버튼을 누른 뒤 이 시간만큼 카운트다운하고 찍어요 (동영상은 시작할 때만). " +
                "카운트다운 중에 다시 누르면 취소돼요. ‘끔’이면 화면의 타이머 설정을 따라요.",
            color = Dim,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DELAY_PRESETS_MS.forEach { ms ->
                FilterChip(
                    selected = state.remoteDelayMs == ms,
                    onClick = { state.updateRemoteDelay(ms) },
                    label = { Text(if (ms == 0L) "끔" else formatDelay(ms)) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(5) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("직접 입력 (초)") },
                suffix = { Text("초") },
                isError = error,
                supportingText = { Text(if (error) "0~60 사이 숫자를 입력해 주세요" else "예: 2.5 · 최대 60초") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { apply() }),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = ::apply, enabled = parsed != null && parsed != state.remoteDelayMs) { Text("적용") }
        }
        Text(
            if (state.remoteDelayMs > 0) "현재: 버튼을 누르고 ${formatDelay(state.remoteDelayMs)} 후 촬영"
            else "현재: 끔 (화면 타이머를 따름)",
            color = Accent,
            fontSize = 13.sp,
        )
    }
}

private fun delayInputText(ms: Long): String =
    if (ms == 0L) "0" else formatDelay(ms).removeSuffix("초")

/** "2.5" → 2500 ms; null unless 0..60 s. Rounded to 0.1 s. */
private fun parseDelayInput(text: String): Long? {
    val seconds = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
    if (seconds < 0 || seconds > 60) return null
    return Math.round(seconds * 10) * 100L
}

private val BURST_PRESETS = listOf(3, 5, 10, 20)
private val BURST_INTERVAL_PRESETS_MS = listOf(500L, 1_000L, 2_000L)

/** Burst details: number of photos and the gap between them (on/off is on the camera screen). */
@Composable
private fun BurstCard(state: AppState) {
    val focus = LocalFocusManager.current
    var input by remember(state.burstCount) { mutableStateOf(state.burstCount.toString()) }
    val parsed = input.trim().toIntOrNull()?.takeIf { it in 2..50 }
    val error = input.isNotBlank() && parsed == null

    fun apply() {
        parsed?.let { state.updateBurstCount(it) }
        focus.clearFocus()
    }

    Card {
        Text("연속 촬영", color = Color.White, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            "카메라 화면의 ‘연속 촬영’ 체크박스로 켜고 끄고, 여기서는 장수와 간격을 정해요. " +
                "켜져 있으면 셔터 버튼이나 이어폰 버튼으로 찍을 때 정한 장수만큼 연속으로 찍어요 " +
                "(이어폰은 지연 시간이 끝난 뒤). 장마다 큰 셔터 소리가 나고, 다 찍으면 ‘띠딩’ 소리가 나요. " +
                "찍는 중에 버튼을 다시 누르면 멈춰요.",
            color = Dim,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(10.dp))
        Text("장수", color = Color.White, fontSize = 13.sp)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BURST_PRESETS.forEach { count ->
                FilterChip(
                    selected = state.burstCount == count,
                    onClick = { state.updateBurstCount(count) },
                    label = { Text("${count}장") },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.filter(Char::isDigit).take(2) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("직접 입력 (장)") },
                suffix = { Text("장") },
                isError = error,
                supportingText = { Text(if (error) "2~50 사이 숫자를 입력해 주세요" else "2~50장") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { apply() }),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = ::apply, enabled = parsed != null && parsed != state.burstCount) { Text("적용") }
        }
        Text("간격", color = Color.White, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BURST_INTERVAL_PRESETS_MS.forEach { ms ->
                FilterChip(
                    selected = state.burstIntervalMs == ms,
                    onClick = { state.updateBurstInterval(ms) },
                    label = { Text(formatDelay(ms)) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            if (state.burstEnabled) {
                "현재: 켜짐 · ${state.burstCount}장, ${formatDelay(state.burstIntervalMs)} 간격"
            } else {
                "현재: 꺼짐 (카메라 화면 체크박스로 켜기) · ${state.burstCount}장, " +
                    "${formatDelay(state.burstIntervalMs)} 간격으로 설정됨"
            },
            color = Accent,
            fontSize = 13.sp,
        )
    }
}
