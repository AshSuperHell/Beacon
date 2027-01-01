package cn.beacon

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

val aliases = mapOf("杭州电子科技大学" to "杭电", "南京邮电大学" to "南邮", "上海交通大学" to "上海交大")

data class Line(val year: Int, val total: Int, val papers: String, val url: String, val label: String = "校线")
internal val Line.title get() = if (label == "专业线") "专业复试线" else if (label == "校线") "学校复试基本线" else label
data class Track(val name: String, val exam: String, val note: String) {
    val papers = exam.split('①','②','③','④').map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("--") }
    val codes = papers.joinToString("  ") { it.take(3) }
}

data class Program(
    val school: String, val area: String, val year: Int, val dept: String, val college: String,
    val code: String, val name: String, val degree: String, val mode: String,
    val plan: Int?, val totalPlan: Int?, val recommendedPlan: Int?,
    val planNote: String = "", val planEstimated: Boolean = false,
    val tracks: List<Track>, val lines: List<Line>, val catalogUrl: String, val planUrl: String,
    val admissions: List<Admission>,
) {
    val id = listOf(year, school, dept, code, mode).joinToString("|")
    val pushFreeShare: Float? get() = recommendedPlan?.takeIf { it >= 0 }
        ?.let { n -> totalPlan?.takeIf { it > 0 }?.let { n.toFloat() / it } }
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
internal fun JSONObject.field(key: String): String {
    require(has(key) && !isNull(key)) { "缺少必填字段：$key" }
    return getString(key).also {
        require(it.isNotBlank()) { "$key 不能为空" }
        require(it.length <= 4096) { "$key 过长" }
        require('|' !in it) { "$key 不能包含 |" }
    }
}
internal fun JSONObject.source(key: String): String = field(key).also {
    val url = runCatching { java.net.URI(it) }.getOrElse { throw IllegalArgumentException("$key 不是合法链接") }
    require(url.scheme == "https" && url.host != null && url.userInfo == null) { "$key 必须是 https 链接" }
}
internal fun JSONObject.number(key: String, range: IntRange) =
    (get(key) as Int).also { require(it in range) }

private fun JSONObject.nullableInt(key: String): Int? {
    if (!has(key) || isNull(key)) return null
    val value = get(key) as? Int ?: throw IllegalArgumentException("$key 必须是整数或 null")
    require(value in 0..100000) { "$key 必须在 0..100000 之间" }
    return value
}

internal fun JSONObject.program(): Program {
    require(!has("planScope")) { "planScope 已废弃：plan 只填统考计划（未知传 null），含推免总计划填 totalPlan，推免人数填 recommendedPlan" }
    val tracks = getJSONArray("tracks").objects().map {
        Track(it.field("name"), it.field("exam"), it.optString("note"))
    }
    require(tracks.isNotEmpty()) { "tracks 至少需要一个研究方向" }
    val lines = getJSONArray("lines").objects().map {
        Line(it.number("year", 1990..2100), it.number("total", 0..500), it.optString("papers", "").take(200), it.source("url"), it.optString("label", "校线").ifBlank { "校线" })
    }.sortedBy { it.year }
    require(lines.distinctBy { it.year to it.label }.size == lines.size) { "同年同口径（校线/院线/专业线）复试线不能重复" }
    val plan = nullableInt("plan")
    val totalPlan = nullableInt("totalPlan")
    val recommendedPlan = nullableInt("recommendedPlan")
    require(plan != null || totalPlan != null || recommendedPlan != null) {
        "plan（统考）、totalPlan（含推免总计划）、recommendedPlan（推免）至少填一项"
    }
    if (plan != null && totalPlan != null) require(plan <= totalPlan) { "统考计划 plan 不能大于含推免总计划 totalPlan" }
    if (recommendedPlan != null && totalPlan != null) require(recommendedPlan <= totalPlan) { "推免人数 recommendedPlan 不能大于 totalPlan" }
    val degreeValue = field("degree").also { require(it == "专硕" || it == "学硕") { "degree 必须是 专硕 或 学硕" } }
    val modeValue = field("mode").also { require(it == "全日制" || it == "非全日制") { "mode 必须是 全日制 或 非全日制" } }
    val note = optString("planNote", "").also { require(it.length <= 200) { "planNote 过长" } }
    return Program(field("school"), field("area"), number("year", 1990..2100),
        field("dept"), field("college"), field("code").also { require(it.matches(Regex("[0-9A-Z]{6}"))) { "code 必须是 6 位专业代码" } },
        field("name"), degreeValue, modeValue, plan, totalPlan, recommendedPlan, note, optBoolean("planEstimated", false),
        tracks, lines, source("catalogUrl"), source("planUrl"),
        optJSONArray("admissions")?.objects().orEmpty().map { it.admission() }.also { records ->
            require(records.distinctBy { it.year to it.scope }.size == records.size) { "录取统计年份和口径不能重复" }
        })
}

@Entity
data class Entry(@PrimaryKey val id: String, val json: String)
@Dao
interface Entries {
    @Query("SELECT * FROM Entry") fun observe(): Flow<List<Entry>>
    @Query("SELECT COUNT(*) FROM Entry") fun count(): Int
    @Query("SELECT * FROM Entry WHERE id = :id") fun get(id: String): Entry?
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun seed(entries: List<Entry>): List<Long>
    @Upsert fun put(entries: List<Entry>)
    @Query("DELETE FROM Entry WHERE id = :id") fun delete(id: String)
}

@Entity(tableName = "SchoolProfile")
data class SchoolProfileRow(
    @PrimaryKey val school: String,
    val area: String,
    val city: String,
    val owner: String,
    val tier: String,
    val subjects: String,
    val identifier: String,
    val website: String,
    val logo: String,
    val updatedAt: Long,
)

@Dao
interface SchoolProfileDao {
    @Query("SELECT * FROM SchoolProfile") fun observe(): Flow<List<SchoolProfileRow>>
    @Query("SELECT * FROM SchoolProfile WHERE school = :school LIMIT 1") suspend fun get(school: String): SchoolProfileRow?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun seed(rows: List<SchoolProfileRow>): List<Long>
    @Upsert suspend fun put(row: SchoolProfileRow)
    @Query("DELETE FROM SchoolProfile WHERE school = :school") suspend fun delete(school: String)
}

@Database(entities = [Entry::class, Institution::class, Major::class,
    Offering::class, StudyTrack::class, Conversation::class, ChatMessage::class,
    ImportedFile::class, AgentHistoryRow::class, SchoolProfileRow::class],
    version = 11, exportSchema = false)
abstract class Catalog : RoomDatabase() {
    abstract fun entries(): Entries
    abstract fun index(): ProgramIndex
    abstract fun chat(): ChatDao
    abstract fun schoolProfiles(): SchoolProfileDao
    internal val gateway by lazy { CatalogGateway(this) }
    companion object {
        @Volatile private var instance: Catalog? = null
        fun open(context: Context) = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, Catalog::class.java, "beacon.db")
                .addMigrations(*CATALOG_MIGRATIONS)
                .build().also { instance = it }
        }
    }
    fun load(stream: InputStream): Int {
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
        val pack = gateway.validate(raw)
        store(pack, Origin.FILE)
        return pack.size
    }

    suspend fun import(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        load(requireNotNull(context.contentResolver.openInputStream(uri)))
    }

    fun decode(rows: List<Entry>) = rows.mapNotNull { row ->
        runCatching { JSONObject(row.json).program() }
            .onFailure { Log.w("BeaconCatalog", "跳过无法解析的项目 ${row.id}", it) }
            .getOrNull()
    }.sortedWith(compareByDescending<Program> { it.year }.thenBy { it.code })
}

//v8 的 planScope 与混合 admitted 拆成明确口径；索引表随新列重建，保留资料库与对话
private val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val migrated = mutableListOf<Pair<Program, String>>()
        db.query("SELECT id, json FROM Entry").use { cursor ->
            while (cursor.moveToNext()) {
                val oldId = cursor.getString(0)
                val raw = JSONObject(cursor.getString(1))
                val scope = raw.optString("planScope", "统考计划")
                raw.remove("planScope")
                val oldPlan = if (raw.isNull("plan")) null else raw.optInt("plan")
                when (scope) {
                    "专业拟招" -> {
                        raw.put("plan", JSONObject.NULL)
                        raw.put("totalPlan", oldPlan ?: JSONObject.NULL)
                        raw.put("planNote", "含推免总计划")
                    }
                    "院系拟招" -> {
                        raw.put("plan", JSONObject.NULL)
                        raw.put("totalPlan", oldPlan ?: JSONObject.NULL)
                        raw.put("planNote", "院系共享名额（含推免）")
                    }
                    else -> raw.put("plan", oldPlan ?: JSONObject.NULL)
                }
                raw.optJSONArray("admissions")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val a = arr.getJSONObject(i)
                        val first = if (!a.isNull("firstChoice")) a.optInt("firstChoice") else null
                        val ad = if (!a.isNull("admitted")) a.optInt("admitted") else null
                        val rec = if (!a.isNull("recommended")) a.optInt("recommended") else null
                        val examAdmitted = first ?: if (ad != null) (ad - (rec ?: 0)).coerceAtLeast(0) else null
                        if (examAdmitted != null) {
                            a.put("admitted", examAdmitted)
                            if (a.optJSONObject("scores")?.optInt("count")?.let { it > examAdmitted } == true) a.remove("scores")
                        } else a.put("admitted", JSONObject.NULL)
                        listOf("firstChoice", "transfers", "low", "mean", "high").forEach { a.remove(it) }
                    }
                }
                runCatching { raw.program() }
                    .onSuccess { migrated += it to raw.toString() }
                    .onFailure { Log.w("BeaconCatalog", "迁移时跳过不兼容项目 $oldId：${it.message}") }
            }
        }
        db.execSQL("DROP TABLE IF EXISTS StudyTrack")
        db.execSQL("DROP TABLE IF EXISTS Offering")
        db.execSQL("DROP TABLE IF EXISTS UpdateRecord")
        db.execSQL("DELETE FROM Entry")
        db.execSQL("DELETE FROM Institution")
        db.execSQL("DELETE FROM Major")
        db.execSQL("""CREATE TABLE Offering (
            id TEXT NOT NULL PRIMARY KEY, majorId TEXT NOT NULL, school TEXT NOT NULL,
            year INTEGER NOT NULL, dept TEXT NOT NULL, college TEXT NOT NULL, title TEXT NOT NULL,
            mode TEXT NOT NULL, plan INTEGER, totalPlan INTEGER, recommendedPlan INTEGER,
            catalogUrl TEXT NOT NULL, planUrl TEXT NOT NULL, origin TEXT NOT NULL, indexedAt INTEGER NOT NULL,
            FOREIGN KEY(id) REFERENCES Entry(id) ON DELETE CASCADE,
            FOREIGN KEY(majorId) REFERENCES Major(majorId), FOREIGN KEY(school) REFERENCES Institution(school))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_Offering_majorId_mode_school ON Offering(majorId,mode,school)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_Offering_school_year_dept_majorId_mode ON Offering(school,year,dept,majorId,mode)")
        db.execSQL("""CREATE TABLE StudyTrack (
            offeringId TEXT NOT NULL, position INTEGER NOT NULL, title TEXT NOT NULL,
            exam TEXT NOT NULL, has408 INTEGER NOT NULL, PRIMARY KEY(offeringId,position),
            FOREIGN KEY(offeringId) REFERENCES Offering(id) ON DELETE CASCADE)""")
        val now = System.currentTimeMillis()
        migrated.forEach { (p, json) ->
            db.insert("Entry", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
                put("id", p.id); put("json", json)
            })
            db.insert("Institution", SQLiteDatabase.CONFLICT_IGNORE, ContentValues().apply {
                put("school", p.school); put("area", p.area); put("alias", aliases[p.school].orEmpty())
            })
            db.insert("Major", SQLiteDatabase.CONFLICT_IGNORE, ContentValues().apply {
                put("majorId", p.majorId); put("code", p.code); put("degree", p.degree)
            })
            db.insert("Offering", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
                put("id", p.id); put("majorId", p.majorId); put("school", p.school)
                put("year", p.year); put("dept", p.dept); put("college", p.college)
                put("title", p.name); put("mode", p.mode)
                put("plan", p.plan); put("totalPlan", p.totalPlan); put("recommendedPlan", p.recommendedPlan)
                put("catalogUrl", p.catalogUrl); put("planUrl", p.planUrl)
                put("origin", Origin.FILE.name); put("indexedAt", now)
            })
            p.tracks.forEachIndexed { i, t ->
                db.insert("StudyTrack", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
                    put("offeringId", p.id); put("position", i); put("title", t.name); put("exam", t.exam)
                    put("has408", if (t.papers.any { it.startsWith("408") }) 1 else 0)
                })
            }
        }
    }
}

private val LEGACY_MIGRATIONS = listOf(
    object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""CREATE TABLE UpdateRecord (
                source TEXT NOT NULL PRIMARY KEY, checked INTEGER NOT NULL,
                next INTEGER NOT NULL, message TEXT NOT NULL, notices TEXT NOT NULL)""")
        }
    },
    object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE Institution (school TEXT NOT NULL PRIMARY KEY, area TEXT NOT NULL, alias TEXT NOT NULL)")
            db.execSQL("CREATE TABLE Major (majorId TEXT NOT NULL PRIMARY KEY, code TEXT NOT NULL, degree TEXT NOT NULL)")
            db.execSQL("CREATE INDEX index_Major_code_degree ON Major(code,degree)")
            db.execSQL("""CREATE TABLE Offering (
                id TEXT NOT NULL PRIMARY KEY, majorId TEXT NOT NULL, school TEXT NOT NULL,
                year INTEGER NOT NULL, dept TEXT NOT NULL, college TEXT NOT NULL, title TEXT NOT NULL,
                mode TEXT NOT NULL, plan INTEGER NOT NULL, planScope TEXT NOT NULL,
                catalogUrl TEXT NOT NULL, planUrl TEXT NOT NULL, origin TEXT NOT NULL, indexedAt INTEGER NOT NULL,
                FOREIGN KEY(id) REFERENCES Entry(id) ON DELETE CASCADE,
                FOREIGN KEY(majorId) REFERENCES Major(majorId), FOREIGN KEY(school) REFERENCES Institution(school))""")
            db.execSQL("CREATE INDEX index_Offering_majorId_mode_school ON Offering(majorId,mode,school)")
            db.execSQL("CREATE UNIQUE INDEX index_Offering_school_year_dept_majorId_mode ON Offering(school,year,dept,majorId,mode)")
            db.execSQL("""CREATE TABLE StudyTrack (
                offeringId TEXT NOT NULL, position INTEGER NOT NULL, title TEXT NOT NULL,
                exam TEXT NOT NULL, has408 INTEGER NOT NULL, PRIMARY KEY(offeringId,position),
                FOREIGN KEY(offeringId) REFERENCES Offering(id) ON DELETE CASCADE)""")
        }
    },
    object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""CREATE TABLE IF NOT EXISTS Conversation (
                id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL,
                created INTEGER NOT NULL, updated INTEGER NOT NULL)""")
            db.execSQL("""CREATE TABLE IF NOT EXISTS ChatMessage (
                id TEXT NOT NULL PRIMARY KEY, conversationId TEXT NOT NULL, role TEXT NOT NULL,
                text TEXT NOT NULL, time INTEGER NOT NULL, fileId TEXT, fileName TEXT,
                note TEXT NOT NULL)""")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_ChatMessage_conversationId ON ChatMessage(conversationId)")
            db.execSQL("""CREATE TABLE IF NOT EXISTS ImportedFile (
                id TEXT NOT NULL PRIMARY KEY, conversationId TEXT NOT NULL, name TEXT NOT NULL,
                text TEXT NOT NULL, created INTEGER NOT NULL)""")
            db.execSQL("""CREATE TABLE IF NOT EXISTS AgentHistory (
                conversationId TEXT NOT NULL, position INTEGER NOT NULL, role TEXT NOT NULL,
                text TEXT NOT NULL, PRIMARY KEY(conversationId, position))""")
        }
    },
    object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""CREATE TABLE IF NOT EXISTS Document (
                url TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, text TEXT NOT NULL,
                school TEXT NOT NULL, category TEXT NOT NULL, date TEXT NOT NULL,
                fetchedAt INTEGER NOT NULL)""")
        }
    },
    object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""CREATE TABLE IF NOT EXISTS ReviewDraft (
                id TEXT NOT NULL PRIMARY KEY, originalJson TEXT, proposedJson TEXT NOT NULL,
                createdAt INTEGER NOT NULL)""")
        }
    },
    object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS ReviewDraft")
        }
    },
    object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE ImportedFile ADD COLUMN workspacePath TEXT NOT NULL DEFAULT ''")
        }
    },
)

private val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS SchoolProfile (
            school TEXT NOT NULL PRIMARY KEY, area TEXT NOT NULL, city TEXT NOT NULL,
            owner TEXT NOT NULL, tier TEXT NOT NULL, subjects TEXT NOT NULL,
            identifier TEXT NOT NULL, website TEXT NOT NULL, logo TEXT NOT NULL,
            updatedAt INTEGER NOT NULL)""")
    }
}

//删除网页原文表 Document，数据库只保留结构化数据与校情；原始文件放应用空间学校文件夹
private val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS Document")
    }
}

private val CATALOG_MIGRATIONS = (LEGACY_MIGRATIONS + listOf(MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11)).toTypedArray()

