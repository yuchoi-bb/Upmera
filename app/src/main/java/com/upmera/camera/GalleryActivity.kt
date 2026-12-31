package com.upmera.camera

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.upmera.camera.ui.UpGalleryScreen
import com.upmera.camera.ui.UpmeraTheme
import com.upmera.camera.update.AppUpdater

/** 업 갤러리 with its own home screen icon. */
class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppUpdater.get(this).checkOnLaunch()
        setContent {
            UpmeraTheme {
                UpGalleryScreen(
                    onClose = ::finish,
                    onCamera = { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                )
            }
        }
    }
}
