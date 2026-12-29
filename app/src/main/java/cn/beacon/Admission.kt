package cn.beacon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class GroupLine(val label: String, val cutoff: Int, val plan: Int?)
data class ScoreSummary(val count: Int, val min: Int, val q1: Double, val median: Double,
                        val q3: Double, val max: Int, val mean: Double?)
data class Band(val start: Int, val selected: Int, val total: Int?)
data class Survey(val college: String, val national: Int, val qualified: Int? = null,
                  val veterans: Int? = null, val exempt: Int? = null)

internal fun Double.pretty() = toString().removeSuffix(".0")
internal fun percent(n: Int?, total: Int?): String? =
    if (n == null || total == null || total <= 0 || n !in 0..total) null else "%.1f%%".format(100.0 * n / total)

data class PublishedStats(val college: String, val firstChoice: Int, val transfers: Int,
                          val low: Int?, val mean: Int?, val high: Int?)

data class Admission(
    val year: Int, val scope: String, val url: String, val groups: List<GroupLine>,
    val applicants: Int?, val interviewed: Int?, val admitted: Int?, val recommended: Int?,
    val firstMax: Int?, val retestMax: Int?, val pass: Int?, val format: String?, val rule: String?,
    val scores: ScoreSummary?, val published: PublishedStats? = null,
    val survey: Survey? = null, val bands: List<Band> = emptyList()
) {
    //比值只用同年、同口径、同项目的人数
    val ratio: String? get() {
        if (survey != null && published == null) return null
        val seats = published?.firstChoice ?: admitted ?: return null
        return if (applicants != null && seats > 0) "%.1f : 1".format(applicants.toDouble() / seats) else null
    }
    val conversion: String? get() = if (interviewed != null && interviewed > 0 && admitted != null)
        "%.1f%%".format(100.0 * admitted / interviewed) else null
}

private fun JSONObject.optional(key: String, range: IntRange = 0..1000000) =
    if (isNull(key)) null else number(key, range)

internal fun JSONObject.admission(): Admission {
    val groups = optJSONArray("groups")?.objects().orEmpty().map {
        GroupLine(it.field("label"), it.number("cutoff", 0..500), it.optional("plan"))
    }
    val score = optJSONObject("scores")?.let { row ->
        val values = listOf("min","q1","median","q3","max").map { (row.get(it) as Number).toDouble() }
        require(values == values.sorted() && values.all { it in 0.0..500.0 })
        val mean = if (row.isNull("mean")) null else row.getDouble("mean").also { require(it in values.first()..values.last()) }
        ScoreSummary(row.number("count", 1..100000), row.number("min", 0..500), values[1], values[2],
            values[3], row.number("max", 0..500), mean)
    }
    val admitted = optional("admitted")
    val interviewed = optional("interviewed")
    if (admitted != null) {
        require(interviewed == null || admitted <= interviewed)
        require(score == null || score.count <= admitted)
    }
    val survey = optional("national")?.let {
        Survey(field("college"), it, optional("qualified"), optional("veterans"), optional("exempt"))
    }
    val bands = optJSONArray("bands")?.objects().orEmpty().map { b ->
        val start = b.number("start", 0..500)
        val selected = b.number("selected", 0..100000)
        val total = b.optional("total", 1..100000)
        require(start % 10 == 0 && (total == null || selected <= total))
        Band(start, selected, total)
    }.sortedByDescending { it.start }
    if (bands.isNotEmpty()) {
        require(bands.size <= 51 && bands.distinctBy { it.start }.size == bands.size)
        require(bands.sumOf { it.selected } == score?.count)
        require(bands.all { it.total == null } || bands.sumOf { requireNotNull(it.total) } == interviewed)
    }
    val published = optional("firstChoice")?.let { first ->
        val transfers = number("transfers", 0..1000000)
        require(admitted == first + transfers + number("recommended", 0..1000000))
        val low = optional("low", 0..500)
        val mean = optional("mean", 0..500)
        val high = optional("high", 0..500)
        require(if (mean == null) low == null && high == null else low != null && high != null && mean in low..high)
        PublishedStats(field("college"), first, transfers, low, mean, high)
    }
    return Admission(number("year",1990..2100), field("scope"), source("url"), groups,
        optional("applicants"), interviewed, admitted, optional("recommended"),
        optional("firstMax",1..500), optional("retestMax",1..1000), optional("pass",0..1000),
        optString("format").ifBlank { null }, optString("rule").ifBlank { null }, score, published, survey, bands)
}

data class HistoryKey(val school: String, val dept: String, val code: String, val mode: String)

class History(val admissions: Map<HistoryKey, List<Admission>>, val passes: JSONObject)

fun readHistory(context: Context): History {
    fun read(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }
    val rows = listOf("admissions.json", "outcomes.json").flatMap { JSONArray(read(it)).objects() }
    return History(rows.groupBy({
        HistoryKey(it.field("school"), it.field("dept"), it.field("code"), it.field("mode"))
    }, { it.admission() }), JSONObject(read("hdu-passes.json")))
}

fun Program.withHistory(history: History): Program {
    val bundled = history.admissions[HistoryKey(school, dept, code, mode)].orEmpty().filter { it.year <= year }
    val records = (admissions + bundled).distinctBy { it.year to it.scope }.sortedByDescending { it.year }.map { a ->
        val extra = history.passes.optJSONObject("$dept|$code|$mode|${a.year}")
        if (school == HDU && a.published != null && extra != null && extra.getInt("applicants") == a.applicants &&
            a.url.startsWith("https://grs.hdu.edu.cn/")) {
            a.copy(survey = Survey(a.published.college, extra.getInt("national"), extra.optional("qualified")))
        } else a
    }
    return copy(admissions = records)
}
