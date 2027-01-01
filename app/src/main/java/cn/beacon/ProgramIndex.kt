package cn.beacon

import androidx.room.*
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

//索引只由库内项目生成，不维护独立名录
@Entity
data class Institution(@PrimaryKey val school: String, val area: String, val alias: String)

@Entity(indices = [Index("code", "degree")])
data class Major(@PrimaryKey val majorId: String, val code: String, val degree: String)

@Entity(
    foreignKeys = [
        ForeignKey(entity = Entry::class, parentColumns = ["id"], childColumns = ["id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Major::class, parentColumns = ["majorId"], childColumns = ["majorId"]),
        ForeignKey(entity = Institution::class, parentColumns = ["school"], childColumns = ["school"])
    ],
    indices = [
        Index("majorId", "mode", "school"),
        Index("school", "year", "dept", "majorId", "mode", unique = true)
    ]
)
data class Offering(
    @PrimaryKey val id: String, val majorId: String, val school: String,
    val year: Int, val dept: String, val college: String, val title: String, val mode: String,
    val plan: Int?, val totalPlan: Int?, val recommendedPlan: Int?, val catalogUrl: String, val planUrl: String,
    val origin: String, val indexedAt: Long
)

@Entity(
    primaryKeys = ["offeringId", "position"],
    foreignKeys = [ForeignKey(entity = Offering::class, parentColumns = ["id"],
        childColumns = ["offeringId"], onDelete = ForeignKey.CASCADE)]
)
data class StudyTrack(val offeringId: String, val position: Int, val title: String, val exam: String, val has408: Boolean)

internal val Program.majorId: String get() {
    val key = "$code|$degree"
    return if (code.matches(Regex("[0-9]{6}"))) key else "$key|$school"
}

data class ProgramFilter(
    val text: String = "", val degree: String = "", val mode: String = "",
    val school: String = "", val only408: Boolean = false, val year: Int? = null,
    val majorId: String = ""
)

data class OfferingRef(val id: String, val majorId: String, val school: String, val code: String,
                       val title: String, val degree: String, val mode: String, val year: Int)

@Dao
abstract class ProgramIndex {
    @Upsert abstract fun institutions(items: List<Institution>)
    @Upsert abstract fun majors(items: List<Major>)
    @Upsert abstract fun offerings(items: List<Offering>)
    @Query("DELETE FROM StudyTrack WHERE offeringId IN (:ids)") abstract fun clearTracks(ids: List<String>)
    @Query("DELETE FROM Offering WHERE id IN (:ids)") abstract fun deleteOfferings(ids: List<String>)
    @Query("DELETE FROM Major WHERE majorId NOT IN (SELECT majorId FROM Offering)") abstract fun pruneMajors()
    @Query("DELETE FROM Institution WHERE school NOT IN (SELECT school FROM Offering)") abstract fun pruneInstitutions()
    @Insert abstract fun tracks(items: List<StudyTrack>)
    @RawQuery(observedEntities = [Offering::class, Major::class, Institution::class, StudyTrack::class])
    protected abstract fun observe(query: SupportSQLiteQuery): Flow<List<OfferingRef>>

    //搜索词一律绑定参数；文本词与 408 条件须命中同一方向
    fun search(filter: ProgramFilter): Flow<List<OfferingRef>> {
        val args = mutableListOf<Any>()
        val sql = buildString {
            append("""SELECT o.id,o.majorId,o.school,m.code,o.title,m.degree,o.mode,o.year
                FROM Offering o JOIN Major m ON o.majorId=m.majorId
                JOIN Institution i ON i.school=o.school WHERE 1=1""")
            fun bind(clause: String, value: Any) { append(clause); args.add(value) }
            if (filter.majorId.isNotBlank()) bind(" AND o.majorId=?", filter.majorId)
            if (filter.school.isNotBlank()) bind(" AND o.school=?", filter.school)
            if (filter.degree.isNotBlank()) bind(" AND m.degree=?", filter.degree)
            if (filter.mode.isNotBlank()) bind(" AND o.mode=?", filter.mode)
            filter.year?.let { bind(" AND o.year=?", it) }
            val terms = filter.text.trim().split(Regex("\\s+")).filter(String::isNotEmpty).distinct()
            if (filter.only408 || terms.isNotEmpty()) {
                append(" AND EXISTS (SELECT 1 FROM StudyTrack t WHERE t.offeringId=o.id")
                if (filter.only408) append(" AND t.has408=1")
                for (term in terms.take(32)) bind(""" AND instr(lower(
                    o.title||' '||m.code||' '||o.college||' '||o.dept||' '||o.school||' '||i.alias||' '||
                    i.area||' '||m.degree||' '||o.mode||' '||o.year||' '||t.title||' '||t.exam),lower(?))>0""", term)
                append(")")
            }
            append(" ORDER BY o.year DESC, o.mode, o.dept, o.school, o.id")
        }
        return observe(SimpleSQLiteQuery(sql, args.toTypedArray()))
    }
}

internal enum class Origin { FILE, REVIEWED }

internal fun Catalog.store(rows: List<Entry>, origin: Origin, insertOnly: Boolean = false) {
    if (rows.isEmpty()) return
    runInTransaction {
        val accepted = if (insertOnly) {
            val added = entries().seed(rows)
            rows.filterIndexed { i, _ -> added[i] != -1L }
        } else {
            entries().put(rows); rows
        }
        val programs = accepted.map { row ->
            JSONObject(row.json).program().also { require(it.id == row.id) }
        }
        val dao = index()
        val now = System.currentTimeMillis()
        dao.institutions(programs.distinctBy { it.school }.map {
            Institution(it.school, it.area, aliases[it.school].orEmpty())
        })
        dao.majors(programs.distinctBy { it.majorId }.map { Major(it.majorId, it.code, it.degree) })
        dao.offerings(programs.map {
            Offering(it.id, it.majorId, it.school, it.year, it.dept, it.college, it.name,
                it.mode, it.plan, it.totalPlan, it.recommendedPlan, it.catalogUrl, it.planUrl, origin.name, now)
        })
        programs.chunked(400).forEach { chunk ->
            dao.clearTracks(chunk.map { it.id })
            dao.tracks(chunk.flatMap { p -> p.tracks.mapIndexed { i, t ->
                StudyTrack(p.id, i, t.name, t.exam, t.papers.any { it.startsWith("408") })
            } })
        }
        dao.pruneMajors()
        dao.pruneInstitutions()
    }
}

internal fun Catalog.removeEntry(id: String) {
    runInTransaction {
        val dao = index()
        dao.clearTracks(listOf(id))
        dao.deleteOfferings(listOf(id))
        entries().delete(id)
        dao.pruneMajors()
        dao.pruneInstitutions()
    }
}
