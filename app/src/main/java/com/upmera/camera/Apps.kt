package com.upmera.camera

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore

/** The camera and the gallery are separate apps that open each other. */
object Apps {
    private const val CAMERA = "com.upmera.camera"
    private const val GALLERY = "com.upmera.gallery"
    private const val GALLERY_APK = "https://github.com/${BuildConfig.UPDATE_REPO}/raw/HEAD/releases/UpmeraGallery.apk"

    /** Tells the gallery which folder the camera puts face photos in. */
    const val EXTRA_FACE_FOLDER = "com.upmera.FACE_FOLDER"

    /** False when 업 갤러리 is not installed. */
    fun openGallery(context: Context, faceFolder: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(GALLERY) ?: return false
        return start(context, intent.putExtra(EXTRA_FACE_FOLDER, faceFolder))
    }

    /** The phone's own gallery app. */
    fun openSystemGallery(context: Context): Boolean =
        start(context, Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)) ||
            start(context, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY))

    fun downloadGallery(context: Context): Boolean = start(context, Intent(Intent.ACTION_VIEW, Uri.parse(GALLERY_APK)))

    /** Upmera, or the phone's own camera without it. */
    fun openCamera(context: Context): Boolean =
        context.packageManager.getLaunchIntentForPackage(CAMERA)?.let { start(context, it) } == true ||
            start(context, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))

    private fun start(context: Context, intent: Intent) =
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
}
