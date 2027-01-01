package com.upmera.camera.gallery

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.upmera.camera.edit.RecognitionException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** One group as it is stored: photo addresses, which one to keep, and remarks. */
data class SavedGroup(val uris: List<String>, val best: Int, val notes: List<String?>)

/**
 * What is known about one day. Photos with an id above [newestId] were added after the
 * day was looked at. [done]: the user decided to keep the rest. [blurry]: addresses of
 * photos with nothing sharp; [turned]: addresses of photos that are not upright, with the
 * degrees clockwise to fix them. Both are null when the day was looked at before this was checked.
 */
data class DayRecord(
    val day: LocalDate, val newestId: Long, val groups: List<SavedGroup>, val done: Boolean, val blurry: List<String>? = emptyList(),
    val turned: Map<String, Int>? = emptyMap(),
)

/** Similar photos of a day that are still there. */
data class DayCleanup(val day: LocalDate, val groups: List<SimilarGroup>) {
    /** Photos that could go. Favorites always stay. */
    val spare: List<GalleryItem> = groups.flatMap { g -> g.items.filterIndexed { i, it -> i != g.best && !it.favorite } }
}

/** Pure decisions about which days to look at and which to show. */
object CleanupPlan {
    /**
     * Days still to look at, yesterday first and then back in time. Today is left out
     * because it can still grow. A day that was looked at never comes back, unless
     * photos were added to it later.
     */
    fun pending(newestIds: Map<LocalDate, Long>, records: Map<LocalDate, DayRecord>, today: LocalDate): List<LocalDate> =
        newestIds.filter { (day, newest) -> day < today && records[day].let { it == null || newest > it.newestId || it.blurry == null || it.turned == null } }
            .keys.sortedDescending()

    /** Days worth cleaning up, the ones with the most spare photos first. */
    fun ranked(records: Collection<DayRecord>, present: Map<String, GalleryItem>): List<DayCleanup> =
        records.filter { !it.done }.map { cleanup(it, present) }.filter { it.spare.isNotEmpty() }
            .sortedWith(compareByDescending<DayCleanup> { it.spare.size }.thenByDescending { it.day })

    /** Blurry photos that are still there, newest first. Favorites are blurry on purpose. */
    fun blurry(records: Collection<DayRecord>, present: Map<String, GalleryItem>): List<GalleryItem> =
        records.flatMap { it.blurry.orEmpty() }.mapNotNull { present[it] }.filter { !it.favorite }.sortedByDescending { it.takenAt }

    /** Photos to put upright, newest first, with the degrees clockwise. */
    fun turned(records: Collection<DayRecord>, present: Map<String, GalleryItem>): List<Pair<GalleryItem, Int>> =
        records.flatMap { it.turned.orEmpty().toList() }.mapNotNull { (uri, turn) -> present[uri]?.let { it to turn } }.sortedByDescending { it.first.takenAt }

    /** A day without the photos that are gone. */
    fun cleanup(record: DayRecord, present: Map<String, GalleryItem>) = DayCleanup(
        record.day,
        record.groups.mapNotNull { g ->
            val left = g.uris.indices.filter { g.uris[it] in present }
            if (left.size < 2) null else SimilarGroup(
                left.map { present.getValue(g.uris[it]) },
                left.indexOf(g.best).coerceAtLeast(0),
                left.map { g.notes[it] },
            )
        },
    )

    fun id(item: GalleryItem): Long = item.uri.lastPathSegment?.toLongOrNull() ?: 0

    fun newestIds(byDay: Map<LocalDate, List<GalleryItem>>): Map<LocalDate, Long> =
        byDay.mapValues { (_, list) -> list.maxOf(::id) }
}

/** Remembers for every day what was found, so no day is looked at twice. */
class CleanupStore private constructor(context: Context) {
    private val db = object : SQLiteOpenHelper(context, "cleanup.db", null, 3) {
        override fun onCreate(db: SQLiteDatabase) =
            db.execSQL("CREATE TABLE days (day TEXT PRIMARY KEY, newest INTEGER NOT NULL, groups TEXT NOT NULL, done INTEGER NOT NULL, blurry TEXT, turned TEXT)")

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) db.execSQL("ALTER TABLE days ADD COLUMN blurry TEXT")
            if (oldVersion < 3) db.execSQL("ALTER TABLE days ADD COLUMN turned TEXT")
        }
    }
    private val state = MutableStateFlow(read())
    val records: StateFlow<Map<LocalDate, DayRecord>> = state

    @Synchronized
    fun save(list: List<DayRecord>) {
        val d = db.writableDatabase
        d.beginTransaction()
        try {
            list.forEach { r ->
                d.insertWithOnConflict(
                    "days", null,
                    ContentValues().apply {
                        put("day", r.day.toString()); put("newest", r.newestId)
                        put("groups", encode(r.groups)); put("done", if (r.done) 1 else 0)
                        put("blurry", r.blurry?.let { JSONArray(it).toString() })
                        put("turned", r.turned?.let { JSONObject(it).toString() })
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        state.update { it + list.associateBy(DayRecord::day) }
    }

    /** The user finds these sharp enough: don't show them as blurry again. */
    fun keepBlurry(uris: Set<String>) = save(
        records.value.values.filter { r -> r.blurry.orEmpty().any { it in uris } }.map { it.copy(blurry = it.blurry.orEmpty() - uris) },
    )

    /** These were put upright, or the user finds them fine as they are. */
    fun forgetTurned(uris: Set<String>) {
        val changed = records.value.values.filter { r -> r.turned.orEmpty().keys.any { it in uris } }
        if (changed.isNotEmpty()) save(changed.map { it.copy(turned = it.turned.orEmpty() - uris) })
    }

    /** Takes [keepBlurry] back for one photo. */
    fun unkeepBlurry(item: GalleryItem) {
        val r = records.value[item.day] ?: return
        save(listOf(r.copy(blurry = (r.blurry.orEmpty() + item.uri.toString()).distinct())))
    }

    fun markDone(day: LocalDate) { records.value[day]?.let { save(listOf(it.copy(done = true))) } }

    @Synchronized
    fun clear() {
        db.writableDatabase.delete("days", null, null)
        state.value = emptyMap()
    }

    private fun read(): Map<LocalDate, DayRecord> =
        db.readableDatabase.query("days", arrayOf("day", "newest", "groups", "done", "blurry", "turned"), null, null, null, null, null).use { c ->
            buildMap {
                while (c.moveToNext()) {
                    val day = LocalDate.parse(c.getString(0))
                    put(day, DayRecord(day, c.getLong(1), decode(c.getString(2)), c.getInt(3) == 1, c.getString(4)?.let(::strings), c.getString(5)?.let(::turns)))
                }
            }
        }

    companion object {
        @Volatile
        private var instance: CleanupStore? = null

        /** Opens the database the first time: call off the main thread. */
        fun get(context: Context): CleanupStore =
            instance ?: synchronized(this) { instance ?: CleanupStore(context.applicationContext).also { instance = it } }

        internal fun encode(groups: List<SavedGroup>): String = JSONArray().apply {
            groups.forEach { g ->
                put(
                    JSONObject().put("best", g.best).put("uris", JSONArray(g.uris))
                        .put("notes", JSONArray().apply { g.notes.forEach { put(it ?: "") } }),
                )
            }
        }.toString()

        private fun turns(json: String): Map<String, Int> = JSONObject(json).let { o -> o.keys().asSequence().associateWith(o::getInt) }

        private fun strings(json: String): List<String> = JSONArray(json).let { a -> (0 until a.length()).map(a::getString) }

        internal fun decode(text: String): List<SavedGroup> = JSONArray(text).let { a ->
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val uris = o.getJSONArray("uris")
                val notes = o.getJSONArray("notes")
                SavedGroup(
                    (0 until uris.length()).map(uris::getString), o.getInt("best"),
                    (0 until notes.length()).map { n -> notes.getString(n).ifEmpty { null } },
                )
            }
        }
    }
}

/** Looks at one day after the other. Runs only after the user asked for it, until all are done. */
object CleanupScan {
    private const val WORK = "similar-photos"

    /** The day being looked at, for the screen. */
    val current = MutableStateFlow<LocalDate?>(null)

    /** The recognition module is still being downloaded; the scan waits for it. */
    val waitingForModule = MutableStateFlow(false)

    fun start(context: Context, onlyCharging: Boolean) = enqueue(context, onlyCharging, ExistingWorkPolicy.REPLACE)

    internal fun enqueue(context: Context, onlyCharging: Boolean, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<CleanupWorker>()
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresCharging(onlyCharging).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
            .setInputData(androidx.work.workDataOf(CleanupWorker.CHARGING to onlyCharging))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
    }

    fun stop(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(WORK) }

    enum class State { OFF, WAITING, RUNNING }

    fun state(context: Context): Flow<State> = WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(WORK).map { list ->
        when {
            list.any { it.state == WorkInfo.State.RUNNING } -> State.RUNNING
            list.any { !it.state.isFinished } -> State.WAITING
            else -> State.OFF
        }
    }

    /** Blocking. Looks at one day and remembers the result. */
    fun scan(context: Context, store: CleanupStore, day: LocalDate, items: List<GalleryItem>, fix: (Bitmap) -> Int, keepGoing: () -> Unit): DayRecord {
        val newest = items.maxOfOrNull(CleanupPlan::id) ?: 0
        val known = store.records.value[day]
        val faults = SimilarPhotos.findFaults(context, items, fix, keepGoing)
        val blurry = faults.blurry.map { it.uri.toString() }
        val turned = faults.turned.entries.associate { (item, turn) -> item.uri.toString() to turn }
        val record = if (known != null && (known.blurry == null || known.turned == null) && newest <= known.newestId) {
            // Similar photos were already looked for; what the user decided stays.
            known.copy(blurry = known.blurry ?: blurry, turned = known.turned ?: turned)
        } else {
            val groups = SimilarPhotos.scanDay(context, items, keepGoing)
            DayRecord(day, newest, groups.map { g -> SavedGroup(g.items.map { it.uri.toString() }, g.best, g.notes) }, done = false, blurry, turned)
        }
        store.save(listOf(record))
        return record
    }
}

class CleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        val context = applicationContext
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) return@withContext Result.failure()
        val started = SystemClock.elapsedRealtime()
        val store = CleanupStore.get(context)
        val byDay = MediaLibrary(context).load().filter { !it.video }.groupBy { it.day }
        val pending = CleanupPlan.pending(CleanupPlan.newestIds(byDay), store.records.value, LocalDate.now())
        var finder: OrientationFinder? = null
        try {
            val orientation = if (pending.isEmpty()) null else OrientationFinder.open(context).also { finder = it }
            var finished = true
            for (day in pending) {
                ensureActive()
                CleanupScan.current.value = day
                CleanupScan.scan(context, store, day, byDay.getValue(day), orientation!!::fix) { ensureActive() }
                CleanupScan.waitingForModule.value = false
                // The system ends background work after 10 minutes: go on in a new run.
                if (SystemClock.elapsedRealtime() - started > MAX_RUN_MS) {
                    CleanupScan.enqueue(context, inputData.getBoolean(CHARGING, false), ExistingWorkPolicy.APPEND_OR_REPLACE)
                    finished = false
                    break
                }
            }
            if (finished) CleanupNotice.show(context, store)
            Result.success()
        } catch (e: RecognitionException) {
            CleanupScan.waitingForModule.value = true
            Result.retry()
        } finally {
            finder?.close()
            CleanupScan.current.value = null
        }
    }

    companion object {
        const val CHARGING = "charging"
        private const val MAX_RUN_MS = 8 * 60_000L
    }
}
