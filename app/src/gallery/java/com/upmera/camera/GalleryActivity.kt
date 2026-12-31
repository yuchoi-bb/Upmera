package com.upmera.camera

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.upmera.camera.gallery.CleanupNotice
import com.upmera.camera.ui.GalleryPrefs
import com.upmera.camera.ui.UpGalleryScreen
import com.upmera.camera.ui.UpmeraTheme
import com.upmera.camera.update.AppUpdater

/** 업 갤러리, an app of its own. */
class GalleryActivity : ComponentActivity() {
    /** Counts notification taps; each opens the cleanup screen. */
    private var openCleanup by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppUpdater.get(this).checkOnLaunch()
        if (savedInstanceState == null) read(intent)
        setContent {
            UpmeraTheme { UpGalleryScreen(onClose = ::finish, onCamera = { Apps.openCamera(this) }, openCleanup = openCleanup) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    private fun read(intent: Intent?) {
        if (intent?.getBooleanExtra(CleanupNotice.EXTRA_OPEN, false) == true) openCleanup++
        intent?.getStringExtra(Apps.EXTRA_FACE_FOLDER)?.let { GalleryPrefs(this).faceFolder = it }
    }
}
