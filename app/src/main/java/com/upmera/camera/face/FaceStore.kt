package com.upmera.camera.face

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** One registered photo of the user's face. Stays in the app's private storage. */
class EnrolledFace(val id: String, val embedding: FloatArray, val thumbnail: File)

/** The user's registered faces: face prints plus a small face crop each, private to the app. */
class FaceStore(context: Context) {

    private val dir = File(context.filesDir, "face").apply { mkdirs() }
    private val index = File(dir, "enrolled.json")

    val faces = mutableStateListOf<EnrolledFace>().apply { addAll(load()) }

    val embeddings: List<FloatArray> get() = faces.map { it.embedding }

    fun add(embedding: FloatArray, crop: Bitmap) {
        val id = UUID.randomUUID().toString()
        val thumb = File(dir, "$id.jpg")
        thumb.outputStream().use { crop.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        faces.add(EnrolledFace(id, embedding, thumb))
        save()
    }

    fun remove(face: EnrolledFace) {
        faces.remove(face)
        face.thumbnail.delete()
        save()
    }

    fun clear() {
        faces.toList().forEach { it.thumbnail.delete() }
        faces.clear()
        save()
    }

    private fun load(): List<EnrolledFace> = runCatching {
        if (!index.exists()) return emptyList()
        val array = JSONArray(index.readText())
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            val e = o.getJSONArray("e")
            EnrolledFace(
                id = o.getString("id"),
                embedding = FloatArray(e.length()) { e.getDouble(it).toFloat() },
                thumbnail = File(dir, o.getString("id") + ".jpg"),
            )
        }
    }.getOrElse { emptyList() }

    private fun save() {
        val array = JSONArray()
        faces.forEach { f ->
            array.put(JSONObject().put("id", f.id).put("e", JSONArray(f.embedding.map { it.toDouble() })))
        }
        val tmp = File(dir, "enrolled.json.tmp")
        tmp.writeText(array.toString())
        tmp.renameTo(index)
    }
}
