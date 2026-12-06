package com.upmera.camera

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.upmera.camera.remote.RemoteInputManager
import com.upmera.camera.ui.UpmeraApp

class MainActivity : ComponentActivity() {

    private lateinit var state: AppState
    private lateinit var remote: RemoteInputManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Remote shooting often means the phone sits untouched for a while.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        state = AppState(this)
        remote = RemoteInputManager(this, state)
        setContent { UpmeraApp(state) }

        // Never replace the app in the middle of a recording.
        state.updater.checkOnLaunch(canInstallNow = { !state.camera.isRecording })
    }

    override fun onResume() {
        super.onResume()
        state.updater.onResume()
        state.camera.refreshLatestMedia()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        remote.handleKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun onDestroy() {
        state.camera.release()
        super.onDestroy()
    }
}
