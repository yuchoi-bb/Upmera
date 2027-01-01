package com.upmera.camera.gallery

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.upmera.camera.GalleryActivity
import com.upmera.camera.R

/** Tells the user once that the background search is finished. */
object CleanupNotice {
    const val EXTRA_OPEN = "com.upmera.OPEN_CLEANUP"
    private const val CHANNEL = "cleanup"
    private const val ID = 1

    /** Whether notifications still have to be allowed (Android 13+). */
    fun needsPermission(context: Context): Boolean = Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun text(similar: Int, bytes: Long, blurry: Int, turned: Int): String {
        val parts = listOfNotNull(
            "비슷한 사진 ${similar}장(${GalleryText.size(bytes)})".takeIf { similar > 0 },
            "흐린 사진 ${blurry}장".takeIf { blurry > 0 },
            "돌아간 사진 ${turned}장".takeIf { turned > 0 },
        )
        return if (parts.isEmpty()) "정리할 사진이 없어요" else parts.joinToString(", ") + "을 정리할 수 있어요"
    }

    @SuppressLint("MissingPermission") // checked first
    fun show(context: Context, store: CleanupStore) {
        if (needsPermission(context)) return
        val present = MediaLibrary(context).load().associateBy { it.uri.toString() }
        val records = store.records.value.values
        val spare = CleanupPlan.ranked(records, present).flatMap { it.spare }
        val message = text(spare.size, spare.sumOf { it.bytes }, CleanupPlan.blurry(records, present).size, CleanupPlan.turned(records, present).size)

        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "사진 정리", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, GalleryActivity::class.java).putExtra(EXTRA_OPEN, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("사진 조사를 마쳤어요")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}
