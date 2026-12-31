package com.upmera.camera

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.upmera.camera.ui.GalleryPrefs
import com.upmera.camera.ui.UpGalleryScreen
import com.upmera.camera.ui.UpmeraTheme
import com.upmera.camera.update.AppUpdater

/** 업 갤러리, an app of its own. */
class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppUpdater.get(this).checkOnLaunch()
        rememberFaceFolder(intent)
        setContent {
            UpmeraTheme { UpGalleryScreen(onClose = ::finish, onCamera = { Apps.openCamera(this) }) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        rememberFaceFolder(intent)
    }

    private fun rememberFaceFolder(intent: Intent?) {
        intent?.getStringExtra(Apps.EXTRA_FACE_FOLDER)?.let { GalleryPrefs(this).faceFolder = it }
    }
}
