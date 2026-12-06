package com.upmera.camera.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log

/** Receives the result of an update install session. */
class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.d("UpmeraUpdater", "install status $status: $message")

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // First update (or Android < 12): the system asks the user to confirm.
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // the system replaces the app; its process ends
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                AppUpdater.instance?.onInstallFailed("업데이트 설치를 취소했어요")
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                AppUpdater.instance?.onInstallFailed(
                    "설치된 앱과 서명이 달라 업데이트할 수 없어요. 앱을 지우고 새로 설치해 주세요.",
                )
            else -> AppUpdater.instance?.onInstallFailed("업데이트 설치에 실패했어요 (${message ?: status})")
        }
    }
}
