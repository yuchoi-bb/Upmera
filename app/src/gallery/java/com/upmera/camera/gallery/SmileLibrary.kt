package com.upmera.camera.gallery

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.upmera.camera.edit.FaceIn
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.edit.PhotoOps
import com.upmera.camera.edit.RecognitionException
import com.upmera.camera.face.FaceMath
import com.upmera.camera.face.MatchLevel
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** How a face was photographed: turned sideways and up/down in degrees, brightness 0..255, and how crisp it is. */
data class FaceView(val yaw: Float, val pitch: Float, val light: Float, val detail: Float)

/** A smiling face kept in the library, with its own copy of that part of the photo. */
data class SavedSmile(
    val id: String,
    /** The photo it came from, so the same one isn't added twice. */
    val source: String,
    val print: FloatArray,
    val face: FaceIn,
    val view: FaceView,
    val smile: Float,
    val used: Int = 0,
) {
    override fun equals(other: Any?) = other is SavedSmile && other.id == id && other.used == used
    override fun hashCode() = id.hashCode()
}

data class SmilePerson(val id: String, val name: String, val smiles: List<SavedSmile> = emptyList())

/** Pure parts of the smile library. */
object SmileLibraryMath {
    const val MAX_PEOPLE = 10
    const val MAX_SMILES = 300
    private val SAME = MatchLevel.NORMAL.threshold

    /** How badly [smile] fits a face seen like [target]; 0 = taken just like it. */
    fun misfit(target: FaceView, smile: SavedSmile): Float {
        val turned = hypot(target.yaw - smile.view.yaw, target.pitch - smile.view.pitch) / 20f
        val light = abs(target.light - smile.view.light) / 80f
        // A crisper smile than needed is fine, a blurrier one isn't.
        val blurry = (1 - smile.view.detail / max(target.detail, 0.01f)).coerceIn(0f, 1f)
        // What was chosen often before is probably liked; it only decides between similar ones.
        return turned + 0.4f * light + 0.5f * blurry + 0.3f * (1 - smile.smile) - 0.02f * min(smile.used, 5)
    }

    fun ranked(target: FaceView, smiles: List<SavedSmile>): List<SavedSmile> = smiles.sortedBy { misfit(target, it) }

    fun fit(target: FaceView, smile: SavedSmile): String {
        val turned = hypot(target.yaw - smile.view.yaw, target.pitch - smile.view.pitch)
        return if (turned <= 8) "각도 잘 맞음" else if (turned <= 18) "각도 비슷함" else "각도 다름"
    }

    /** Whose face it is: the most alike person, if alike enough. */
    fun who(print: FloatArray, people: List<SmilePerson>): SmilePerson? = people
        .mapNotNull { p -> FaceMath.bestScore(print, p.smiles.map { it.print })?.let { p to it } }
        .filter { it.second >= SAME }.maxByOrNull { it.second }?.first

    /**
     * For a person without photos yet: the face that appears alone in a photo and is in the
     * most of the [photos] (prints of all faces in each). Null when nobody is alone.
     */
    fun newcomer(photos: List<List<FloatArray>>): FloatArray? = photos.filter { it.size == 1 }.map { it[0] }
        .maxByOrNull { p -> photos.count { faces -> faces.any { FaceMath.similarityScore(p, it) >= SAME } } }

    /** Position of [person]'s face among [faces], unless it looks more like somebody in [others]. */
    fun find(person: List<FloatArray>, others: List<SmilePerson>, faces: List<FloatArray?>): Int? = faces.indices
        .mapNotNull { i -> faces[i]?.let { f -> FaceMath.bestScore(f, person)?.let { Triple(i, it, f) } } }
        .filter { (_, score, f) -> score >= SAME && others.none { o -> (FaceMath.bestScore(f, o.smiles.map { it.print }) ?: 0f) > score } }
        .maxByOrNull { it.second }?.first
}

/** What became of the photos that were to be added. */
data class AddResult(
    val added: Int = 0, val twice: Int = 0, val notSmiling: Int = 0, val somebodyElse: Int = 0, val unreadable: Int = 0,
    /** Nobody was alone in a photo, so it isn't clear who the new person is. */
    val unclear: Boolean = false, val full: Boolean = false,
) {
    fun text(): String {
        if (unclear) return "누구의 얼굴인지 알 수 없어요. 처음에는 그 사람이 혼자 나온 웃는 사진을 한 장 이상 넣어 주세요"
        val left = listOfNotNull(
            "웃지 않은 사진 ${notSmiling}장".takeIf { notSmiling > 0 },
            "다른 사람이거나 얼굴이 없는 사진 ${somebodyElse}장".takeIf { somebodyElse > 0 },
            "이미 있는 사진 ${twice}장".takeIf { twice > 0 },
            "열지 못한 사진 ${unreadable}장".takeIf { unreadable > 0 },
        )
        return (if (added > 0) "웃는 얼굴 ${added}장을 넣었어요" else "넣은 사진이 없어요") +
            (if (left.isEmpty()) "" else ". 뺀 것: " + left.joinToString(", ")) + if (full) ". 가득 차서 더 넣을 수 없어요" else ""
    }
}

/**
 * Smiling faces by person, kept inside the app and never sent or backed up anywhere.
 * People and smiles are read from the main thread; adding and files block.
 */
class SmileLibrary private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val dir = File(appContext.noBackupFilesDir, "smiles").apply { mkdirs() }
    private val index = File(dir, "index.json")

    var people by mutableStateOf(read()); private set

    fun person(id: String): SmilePerson? = people.firstOrNull { it.id == id }
    fun file(smile: SavedSmile): File = File(dir, "${smile.id}.jpg")
    fun uri(smile: SavedSmile): Uri = Uri.fromFile(file(smile))

    /** An error to show, or null when [name] can be used (for [except], when renaming). */
    fun problem(name: String, except: String? = null): String? = when {
        name.isBlank() -> "이름을 써 주세요"
        people.any { it.id != except && it.name == name.trim() } -> "이미 있는 이름이에요"
        except == null && people.size >= SmileLibraryMath.MAX_PEOPLE -> "${SmileLibraryMath.MAX_PEOPLE}명까지 넣을 수 있어요"
        else -> null
    }

    fun addPerson(name: String): SmilePerson? {
        if (problem(name) != null) return null
        return SmilePerson(UUID.randomUUID().toString(), name.trim()).also { p -> change { it + p } }
    }

    fun rename(id: String, name: String) {
        if (problem(name, except = id) == null) update(id) { it.copy(name = name.trim()) }
    }

    fun removePerson(id: String) {
        person(id)?.let { remove(id, it.smiles) }
        change { list -> list.filter { it.id != id } }
    }

    fun remove(id: String, smiles: Collection<SavedSmile>) {
        val gone = smiles.map { it.id }.toSet()
        update(id) { p -> p.copy(smiles = p.smiles.filter { it.id !in gone }) }
        smiles.forEach { file(it).delete() }
    }

    fun countUse(smileId: String) = change { list ->
        list.map { p -> p.copy(smiles = p.smiles.map { if (it.id == smileId) it.copy(used = it.used + 1) else it }) }
    }

    /** Adds the smiles of one person found in [photos]. [onProgress]: done so far, 0..1; throw there to stop. */
    fun add(id: String, photos: List<Uri>, search: SmileSearch, onProgress: (Float) -> Unit): AddResult {
        val start = person(id) ?: return AddResult()
        val known = start.smiles.map { it.source }.toSet()
        val fresh = photos.distinct().filter { it.toString() !in known }
        var unreadable = 0
        val seen = fresh.mapIndexedNotNull { i, uri ->
            onProgress(i * 0.7f / fresh.size)
            try {
                uri to search.faces(PhotoFiles.load(appContext, uri, maxSide = 1600))
            } catch (e: Exception) {
                if (e is CancellationException || (e as? RecognitionException)?.moduleMissing == true) throw e
                unreadable++
                null
            }
        }
        var prints = start.smiles.map { it.print }
        if (prints.isEmpty() && seen.isNotEmpty()) {
            prints = listOf(SmileLibraryMath.newcomer(seen.map { (_, f) -> f.mapNotNull { it.print } }) ?: return AddResult(unclear = true))
        }
        val others = people.filter { it.id != id }
        var result = AddResult(twice = photos.size - fresh.size, unreadable = unreadable)
        seen.forEachIndexed { i, (uri, faces) ->
            onProgress(0.7f + i * 0.3f / seen.size)
            val at = SmileLibraryMath.find(prints, others, faces.map { it.print })
            val face = at?.let { faces[it] }
            result = when {
                face == null -> result.copy(somebodyElse = result.somebodyElse + 1)
                face.smile < SmileMath.SMILING || (face.eyes ?: 1f) < SmileMath.EYES_CLOSED -> result.copy(notSmiling = result.notSmiling + 1)
                (person(id) ?: return result).smiles.size >= SmileLibraryMath.MAX_SMILES -> return result.copy(full = true)
                else -> {
                    val name = UUID.randomUUID().toString()
                    val cut = cut(PhotoFiles.load(appContext, uri, maxSide = 3000), face.place!!, File(dir, "$name.jpg"))
                    update(id) { it.copy(smiles = it.smiles + SavedSmile(name, uri.toString(), face.print!!, cut, face.view!!, face.smile)) }
                    result.copy(added = result.added + 1)
                }
            }
        }
        return result
    }

    /** Saves the surroundings of a face; enough for [com.upmera.camera.edit.SideBySide]. */
    private fun cut(photo: Bitmap, face: FaceIn, to: File): FaceIn {
        val s = photo.width.toFloat() / face.width
        val p = FloatArray(face.points.size) { face.points[it] * s }
        val eyes = hypot(p[2] - p[0], p[3] - p[1])
        val x = ((p[0] + p[2]) / 2 - eyes * 2.4f).toInt().coerceIn(0, photo.width - 1)
        val y = ((p[1] + p[3]) / 2 - eyes * 2.2f).toInt().coerceIn(0, photo.height - 1)
        val w = (eyes * 4.8f).toInt().coerceIn(1, photo.width - x)
        val h = (eyes * 5.4f).toInt().coerceIn(1, photo.height - y)
        val part = PhotoOps.small(Bitmap.createBitmap(photo, x, y, w, h), 1400)
        to.outputStream().use { part.compress(Bitmap.CompressFormat.JPEG, 94, it) }
        val t = part.width.toFloat() / w
        return FaceIn(FloatArray(p.size) { (p[it] - if (it % 2 == 0) x else y) * t }, part.width)
    }

    private fun update(id: String, how: (SmilePerson) -> SmilePerson) = change { list -> list.map { if (it.id == id) how(it) else it } }

    @Synchronized
    private fun change(how: (List<SmilePerson>) -> List<SmilePerson>) {
        people = how(people)
        val all = JSONArray()
        for (p in people) {
            val smiles = JSONArray()
            for (s in p.smiles) smiles.put(
                JSONObject().put("id", s.id).put("source", s.source).put("print", array(s.print))
                    .put("points", array(s.face.points)).put("width", s.face.width).put("smile", s.smile.toDouble()).put("used", s.used)
                    .put("view", array(floatArrayOf(s.view.yaw, s.view.pitch, s.view.light, s.view.detail))),
            )
            all.put(JSONObject().put("id", p.id).put("name", p.name).put("smiles", smiles))
        }
        // Never half written, even if the phone goes off right now.
        val next = File(dir, "index.new")
        next.writeText(all.toString())
        next.renameTo(index)
    }

    private fun read(): List<SmilePerson> = runCatching {
        if (!index.exists()) return emptyList()
        objects(JSONArray(index.readText())).map { p ->
            SmilePerson(
                p.getString("id"), p.getString("name"),
                objects(p.getJSONArray("smiles")).map { s ->
                    val v = floats(s.getJSONArray("view"))
                    SavedSmile(
                        s.getString("id"), s.getString("source"), floats(s.getJSONArray("print")),
                        FaceIn(floats(s.getJSONArray("points")), s.getInt("width")), FaceView(v[0], v[1], v[2], v[3]),
                        s.getDouble("smile").toFloat(), s.getInt("used"),
                    )
                }.filter { file(it).exists() },
            )
        }
    }.onFailure {
        // Keep what can't be read instead of overwriting it with the next change.
        android.util.Log.w("SmileLibrary", "unreadable", it)
        index.renameTo(File(dir, "index.broken"))
    }.getOrDefault(emptyList())

    private fun array(v: FloatArray) = JSONArray().apply { v.forEach { put(it.toDouble()) } }
    private fun floats(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }
    private fun objects(a: JSONArray) = List(a.length()) { a.getJSONObject(it) }

    companion object {
        @Volatile private var instance: SmileLibrary? = null
        fun get(context: Context): SmileLibrary = instance ?: synchronized(this) { instance ?: SmileLibrary(context).also { instance = it } }

        /** Reads everything from the files again, as after a restart. Only for tests. */
        internal fun reopen(context: Context): SmileLibrary = SmileLibrary(context)
    }
}
