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
    val takenAt: Long = 0,
) {
    override fun equals(other: Any?) = other is SavedSmile && other.id == id && other.used == used
    override fun hashCode() = id.hashCode()
}

/**
 * [known]: prints of faces the user said are this person, smiling or not; they stay when smiles
 * are removed. [strangers]: faces that were taken for this person, and the user said they aren't.
 */
data class SmilePerson(
    val id: String, val name: String, val smiles: List<SavedSmile> = emptyList(),
    val known: List<FloatArray> = emptyList(), val strangers: List<FloatArray> = emptyList(),
) {
    val prints: List<FloatArray> get() = known + smiles.map { it.print }
}

/** [left]: there are photos that haven't been looked at yet. */
data class GatherResult(val added: Int, val left: Boolean, val full: Boolean = false)

/** Pure parts of the smile library. */
object SmileLibraryMath {
    const val MAX_PEOPLE = 10
    const val MAX_SMILES = 300
    private val SAME = MatchLevel.NORMAL.threshold
    /** Photos taken within this time look the same; one of them is enough when collecting. */
    const val APART_MS = 60_000L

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
        .mapNotNull { p -> FaceMath.bestScore(print, p.prints)?.let { p to it } }
        .filter { (p, score) -> score >= SAME && !stranger(print, p.strangers, score) }.maxByOrNull { it.second }?.first

    private fun stranger(print: FloatArray, strangers: List<FloatArray>, score: Float) = (FaceMath.bestScore(print, strangers) ?: 0f) > score

    /** How much a smile looks like the person it is kept for: to the faces the user named, or else to the other smiles. */
    private fun likeness(smile: SavedSmile, person: SmilePerson): Float = FaceMath.bestScore(smile.print, person.known)
        ?: person.smiles.filter { it.id != smile.id }.map { FaceMath.similarityScore(smile.print, it.print) }.average().toFloat().takeIf { !it.isNaN() } ?: 1f

    /** The least alike first, so that wrong faces are easy to find. */
    fun doubtful(person: SmilePerson): List<SavedSmile> = person.smiles.sortedBy { likeness(it, person) }

    /** Smiles that look more like a stranger than like the person. */
    fun suspects(person: SmilePerson): List<SavedSmile> = person.smiles.filter { s ->
        (FaceMath.bestScore(s.print, person.strangers) ?: 0f).let { it >= SAME && it > likeness(s, person) }
    }

    /**
     * For a person without photos yet: the face that appears alone in a photo and is in the
     * most of the [photos] (prints of all faces in each). Null when nobody is alone.
     */
    fun newcomer(photos: List<List<FloatArray>>): FloatArray? = photos.filter { it.size == 1 }.map { it[0] }
        .maxByOrNull { p -> photos.count { faces -> faces.any { FaceMath.similarityScore(p, it) >= SAME } } }

    /** Position of [person]'s face among [faces], unless it looks more like somebody in [others]. */
    fun find(person: List<FloatArray>, others: List<SmilePerson>, faces: List<FloatArray?>, threshold: Float = SAME, strangers: List<FloatArray> = emptyList()): Int? = faces.indices
        .mapNotNull { i -> faces[i]?.let { f -> FaceMath.bestScore(f, person)?.let { Triple(i, it, f) } } }
        .filter { (_, score, f) -> score >= threshold && !stranger(f, strangers, score) && others.none { o -> (FaceMath.bestScore(f, o.prints) ?: 0f) > score } }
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
        looked(id).delete()
        change { list -> list.filter { it.id != id } }
    }

    fun remove(id: String, smiles: Collection<SavedSmile>) {
        val gone = smiles.map { it.id }.toSet()
        update(id) { p -> p.copy(smiles = p.smiles.filter { it.id !in gone }) }
        smiles.forEach { file(it).delete() }
    }

    /**
     * Removes [smiles] because they show somebody else, and remembers those faces so they don't
     * come back. Returns other smiles that are probably the same stranger.
     */
    fun notThem(id: String, smiles: Collection<SavedSmile>): List<SavedSmile> {
        remove(id, smiles)
        update(id) { it.copy(strangers = (it.strangers + smiles.map { s -> s.print }).takeLast(200)) }
        return person(id)?.let(SmileLibraryMath::suspects).orEmpty()
    }

    fun countUse(smileId: String) = change { list ->
        list.map { p -> p.copy(smiles = p.smiles.map { if (it.id == smileId) it.copy(used = it.used + 1) else it }) }
    }

    /** The user said this face is [id]. Photos looked at before may show them after all. */
    fun know(id: String, print: FloatArray) {
        update(id) { it.copy(known = (it.known + print).takeLast(20)) }
        looked(id).delete()
    }

    /** Photos already gone through for a person, one per line. */
    private fun looked(id: String) = File(dir, "$id.looked")

    /**
     * Goes through [photos] (newest first) until [want] new smiles of a known person are in the
     * library, and goes on from there the next time. [onProgress]: photos done of all; throw there to stop.
     */
    fun gather(id: String, photos: List<GalleryItem>, want: Int, search: SmileSearch, onProgress: (Int, Int) -> Unit): GatherResult {
        val start = person(id) ?: return GatherResult(0, false)
        val log = looked(id)
        val before = (if (log.exists()) log.readLines().toSet() else emptySet()) + start.smiles.map { it.source }
        val list = photos.filter { SimilarPhotos.counts(it) }
        var added = 0
        log.appendingLines { done ->
            list.forEachIndexed { i, item ->
                val key = item.uri.toString()
                if (key in before) return@forEachIndexed
                onProgress(i, list.size)
                val now = person(id) ?: return GatherResult(added, false)
                if (now.smiles.size >= SmileLibraryMath.MAX_SMILES) return GatherResult(added, left = false, full = true)
                if (now.smiles.none { it.takenAt > 0 && abs(it.takenAt - item.takenAt) < SmileLibraryMath.APART_MS }) try {
                    val faces = search.smiling(PhotoFiles.load(appContext, item.uri, maxSide = 1200))
                    SmileLibraryMath.find(now.prints, people.filter { it.id != id }, faces.map { it.print }, MatchLevel.STRICT.threshold, now.strangers)?.let {
                        save(id, item.uri, faces[it], item.takenAt)
                        added++
                    }
                } catch (e: Exception) {
                    if (e is CancellationException || (e as? RecognitionException)?.moduleMissing == true) throw e
                    android.util.Log.w("SmileLibrary", "skipped ${item.name}", e) // one broken file must not stop everything
                }
                done(key)
                if (added >= want) return GatherResult(added, left = list.drop(i + 1).any { it.uri.toString() !in before })
            }
        }
        return GatherResult(added, left = false)
    }

    private inline fun File.appendingLines(use: ((String) -> Unit) -> Unit) =
        java.io.FileWriter(this, true).use { w -> use { line -> w.write(line + "\n"); w.flush() } }

    private fun save(id: String, uri: Uri, face: SmileFace, takenAt: Long = 0) {
        val name = UUID.randomUUID().toString()
        val cut = cut(PhotoFiles.load(appContext, uri, maxSide = 3000), face.place!!, File(dir, "$name.jpg"))
        update(id) { it.copy(smiles = it.smiles + SavedSmile(name, uri.toString(), face.print!!, cut, face.view!!, face.smile, takenAt = takenAt)) }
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
        var prints = start.prints
        if (prints.isEmpty() && seen.isNotEmpty()) {
            val new = SmileLibraryMath.newcomer(seen.map { (_, f) -> f.mapNotNull { it.print } }) ?: return AddResult(unclear = true)
            prints = listOf(new)
            know(id, new)
        }
        val others = people.filter { it.id != id }
        var result = AddResult(twice = photos.size - fresh.size, unreadable = unreadable)
        seen.forEachIndexed { i, (uri, faces) ->
            onProgress(0.7f + i * 0.3f / seen.size)
            val at = SmileLibraryMath.find(prints, others, faces.map { it.print }, strangers = start.strangers)
            val face = at?.let { faces[it] }
            result = when {
                face == null -> result.copy(somebodyElse = result.somebodyElse + 1)
                face.smile < SmileMath.SMILING -> // eyes don't matter: sunglasses look like closed eyes
                    result.copy(notSmiling = result.notSmiling + 1)
                (person(id) ?: return result).smiles.size >= SmileLibraryMath.MAX_SMILES -> return result.copy(full = true)
                else -> {
                    save(id, uri, face)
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
                    .put("points", array(s.face.points)).put("width", s.face.width).put("smile", s.smile.toDouble()).put("used", s.used).put("taken", s.takenAt)
                    .put("view", array(floatArrayOf(s.view.yaw, s.view.pitch, s.view.light, s.view.detail))),
            )
            all.put(
                JSONObject().put("id", p.id).put("name", p.name).put("smiles", smiles)
                    .put("known", JSONArray().apply { p.known.forEach { put(array(it)) } })
                    .put("strangers", JSONArray().apply { p.strangers.forEach { put(array(it)) } }),
            )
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
                        s.getDouble("smile").toFloat(), s.getInt("used"), s.optLong("taken"),
                    )
                }.filter { file(it).exists() },
                prints(p.optJSONArray("known")), prints(p.optJSONArray("strangers")),
            )
        }
    }.onFailure {
        // Keep what can't be read instead of overwriting it with the next change.
        android.util.Log.w("SmileLibrary", "unreadable", it)
        index.renameTo(File(dir, "index.broken"))
    }.getOrDefault(emptyList())

    private fun array(v: FloatArray) = JSONArray().apply { v.forEach { put(it.toDouble()) } }
    private fun floats(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }
    private fun prints(a: JSONArray?) = a?.let { List(it.length()) { i -> floats(it.getJSONArray(i)) } }.orEmpty()
    private fun objects(a: JSONArray) = List(a.length()) { a.getJSONObject(it) }

    companion object {
        @Volatile private var instance: SmileLibrary? = null
        fun get(context: Context): SmileLibrary = instance ?: synchronized(this) { instance ?: SmileLibrary(context).also { instance = it } }

        /** Reads everything from the files again, as after a restart. Only for tests. */
        internal fun reopen(context: Context): SmileLibrary = SmileLibrary(context)
    }
}
