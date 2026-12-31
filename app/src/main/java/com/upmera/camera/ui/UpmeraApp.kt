package com.upmera.camera.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.upmera.camera.AppState
import com.upmera.camera.Screen

val Accent = Color(0xFFFFC83D)

@Composable
fun UpmeraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Color.Black,
            secondary = Accent,
            background = Color.Black,
            surface = Color(0xFF15171C),
        ),
        content = content,
    )
}

@Composable
fun UpmeraApp(state: AppState) {
    UpmeraTheme {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        var cameraGranted by remember {
            mutableStateOf(
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED,
            )
        }
        var asked by remember { mutableStateOf(false) }
        val launcher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { result ->
            asked = true
            cameraGranted = result[Manifest.permission.CAMERA] == true || cameraGranted
        }

        LaunchedEffect(Unit) {
            val needAudio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            if (!cameraGranted || needAudio) {
                launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
            }
        }

        // The user may grant the permission in system settings and come back.
        LifecycleResumeEffect(Unit) {
            if (!cameraGranted) {
                cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
            }
            onPauseOrDispose {}
        }

        LaunchedEffect(cameraGranted) {
            if (cameraGranted) state.camera.bind(lifecycleOwner)
        }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (!cameraGranted) {
                PermissionScreen(
                    asked = asked,
                    onRequest = {
                        launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                    },
                    onOpenSettings = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(Uri.fromParts("package", context.packageName, null)),
                        )
                    },
                )
            } else {
                CameraScreen(state)
                if (state.screen == Screen.REMOTE_SETTINGS) {
                    BackHandler { state.screen = Screen.CAMERA }
                    RemoteSettingsScreen(state, onBack = { state.screen = Screen.CAMERA })
                }
                if (state.screen == Screen.GALLERY) {
                    UpGalleryScreen(
                        onClose = {
                            state.screen = Screen.CAMERA
                            state.camera.refreshLatestMedia()
                        },
                        onCamera = {
                            state.screen = Screen.CAMERA
                            state.camera.refreshLatestMedia()
                        },
                    )
                }
                if (state.screen == Screen.FACE_SETTINGS) {
                    BackHandler { state.screen = Screen.CAMERA }
                    FaceSettingsScreen(state, onBack = { state.screen = Screen.CAMERA })
                }
            }
        }
    }
}

@Composable
private fun PermissionScreen(asked: Boolean, onRequest: () -> Unit, onOpenSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("카메라 권한이 필요해요", style = MaterialTheme.typography.headlineSmall, color = Color.White)
        Spacer(Modifier.height(12.dp))
        Text(
            "사진과 동영상을 찍으려면 카메라 권한을, 동영상에 소리를 담으려면 마이크 권한을 허용해 주세요.",
            color = Color.White.copy(alpha = 0.75f),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequest) { Text("권한 허용하기") }
        if (asked) {
            TextButton(onClick = onOpenSettings) { Text("설정에서 직접 허용하기") }
        }
    }
}
