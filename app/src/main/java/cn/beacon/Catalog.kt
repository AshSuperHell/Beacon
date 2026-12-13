package cn.beacon

import android.content.Context
import android.net.Uri
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

data class Line(val year: Int, val total: Int, val papers: String, val url: String, val label: String = "校线")
data class Track(val name: String, val exam: String, val note: String) {
    val papers = exam.split('①','②','③','④').filter { it.isNotBlank() && !it.startsWith("--") }
    val codes = papers.joinToString("  ") { it.take(3) }
}

data class Program(
    val school: String, val area: String, val year: Int, val dept: String, val college: String,
    val code: String, val name: String, val degree: String, val mode: String, val plan: Int,
    val tracks: List<Track>, val lines: List<Line>, val catalogUrl: String, val planUrl: String,
    val admissions: List<Admission>,
    val planScope: String = "统考计划",
) {
    val id = listOf(year, school, dept, code, mode).joinToString("|")
    val exams = tracks.distinctBy { it.exam }
    val sharedPlan get() = planScope == "院系拟招"
    val planLabel get() = if (planScope == "统考计划") planScope else "$planScope（含推免）"
    val searchable = listOf(school, aliases[school].orEmpty(), area, year, dept, college, code, name, degree, mode).joinToString(" ")
    fun matches(words: List<String>, filter: String): Boolean {
        if (filter != "全部" && filter != degree && filter != "408") return false
        return tracks.any { track ->
            (filter != "408" || track.papers.any { it.startsWith("408") }) &&
                words.all { searchable.contains(it, true) || track.exam.contains(it, true) || track.name.contains(it, true) }
        }
    }
}

internal fun JSONArray.objects() = List(length()) { getJSONObject(it) }
internal fun JSONObject.field(key: String) = getString(key).also {
    require(it.isNotBlank() && it.length <= 4096 && '|' !in it)
}
internal fun JSONObject.source(key: String): String = field(key).also {
    val url = java.net.URI(it)
    require(url.scheme == "https" && url.host != null && url.userInfo == null)
}
internal fun JSONObject.number(key: String, range: IntRange) =
    (get(key) as Int).also { require(it in range) }

internal fun JSONObject.program(): Program {
    val tracks = getJSONArray("tracks").objects().map {
        Track(it.field("name"), it.field("exam"), it.optString("note"))
    }
    require(tracks.isNotEmpty())
    val lines = getJSONArray("lines").objects().map {
        Line(it.number("year", 1990..2100), it.number("total", 0..500), it.field("papers"), it.source("url"), it.optString("label", "校线"))
    }.sortedBy { it.year }
    require(lines.distinctBy { it.year }.size == lines.size)
    return Program(field("school"), field("area"), number("year", 1990..2100),
        field("dept"), field("college"), field("code"), field("name"),
        // The first bundled pack misclassified SJTU's 049901. Correct older local copies too.
        if (field("school") == "上海交通大学" && getInt("year") == 2027 && field("code") == "049901") "学硕"
        else field("degree").also { require(it == "专硕" || it == "学硕") },
        field("mode"), number("plan", 0..100000), tracks, lines, source("catalogUrl"), source("planUrl"),
        optJSONArray("admissions")?.objects().orEmpty().map { it.admission() }.also { records ->
            require(records.distinctBy { it.year to it.scope }.size == records.size)
        }, optString("planScope", "统考计划").also { require(it in setOf("统考计划", "专业拟招", "院系拟招")) })
}

@Entity
data class Entry(@PrimaryKey val id: String, val json: String)
@Dao
interface Entries {
    @Query("SELECT * FROM Entry") fun observe(): Flow<List<Entry>>
    @Query("SELECT * FROM Entry WHERE id LIKE '2027|上海交通大学|%|全日制'") fun sjtu(): List<Entry>
    @Query("SELECT COUNT(*) FROM Entry") fun count(): Int
    @Query("SELECT * FROM Entry WHERE id LIKE :pattern") fun school(pattern: String): List<Entry>
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun seed(entries: List<Entry>)
    @Upsert fun put(entries: List<Entry>)
}
@Entity
data class UpdateRecord(
    @PrimaryKey val source: String,
    val checked: Long = 0,
    val next: Long = 0,
    val message: String = "",
    val notices: String = "[]"
)

@Dao
interface UpdateRecords {
    @Query("SELECT * FROM UpdateRecord") fun observe(): Flow<List<UpdateRecord>>
    @Query("SELECT * FROM UpdateRecord WHERE source = :key") fun get(key: String): UpdateRecord?
    @Upsert fun put(record: UpdateRecord)
}

@Database(entities = [Entry::class, UpdateRecord::class], version = 2, exportSchema = false)
abstract class Catalog : RoomDatabase() {
    abstract fun entries(): Entries
    abstract fun updates(): UpdateRecords
    val updater by lazy { ManualUpdater(this) }
    companion object {
        @Volatile private var instance: Catalog? = null
        fun open(context: Context) = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, Catalog::class.java, "beacon.db")
                .addMigrations(object : Migration(1, 2) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL("""CREATE TABLE UpdateRecord (
                            source TEXT NOT NULL PRIMARY KEY, checked INTEGER NOT NULL,
                            next INTEGER NOT NULL, message TEXT NOT NULL, notices TEXT NOT NULL)""")
                    }
                }).build().also { instance = it }
        }
    }
    fun load(stream: InputStream, seed: Boolean = false): Int {
        val limit = 8 * 1024 * 1024
        val raw = stream.bufferedReader().use { reader ->
            val buffer = CharArray(8192)
            buildString {
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    require(length + count <= limit)
                    append(buffer, 0, count)
                }
            }
        }
        val pack = JSONArray(raw).objects().map { Entry(it.program().id, it.toString()) }
        require(pack.isNotEmpty() && pack.distinctBy { it.id }.size == pack.size)
        if (seed) entries().seed(pack) else entries().put(pack)
        return pack.size
    }

    suspend fun import(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        load(requireNotNull(context.contentResolver.openInputStream(uri)))
    }

    fun decode(rows: List<Entry>) = rows.map { JSONObject(it.json).program() }
        .sortedWith(compareBy<Program> { it.sharedPlan }.thenByDescending { it.plan })
}
