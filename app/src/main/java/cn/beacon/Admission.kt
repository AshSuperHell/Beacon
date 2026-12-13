package cn.beacon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class GroupLine(val label: String, val cutoff: Int, val plan: Int?)
data class ScoreSummary(val count: Int, val min: Int, val q1: Int, val median: Int, val q3: Int, val max: Int)

data class PublishedStats(val college: String, val firstChoice: Int, val transfers: Int,
                          val low: Int?, val mean: Int?, val high: Int?)

data class Admission(
    val year: Int, val scope: String, val url: String, val groups: List<GroupLine>,
    val applicants: Int?, val interviewed: Int?, val admitted: Int?, val recommended: Int?,
    val firstMax: Int?, val retestMax: Int?, val pass: Int?, val format: String?, val rule: String?,
    val scores: ScoreSummary?, val published: PublishedStats? = null
) {
    // Ratios only use counts from the same year, scope and program.
    val ratio: String? get() {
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
        val values = listOf("min","q1","median","q3","max").map { row.number(it, 0..500) }
        require(values == values.sorted())
        ScoreSummary(row.number("count", 1..100000), values[0], values[1], values[2], values[3], values[4])
    }
    val admitted = optional("admitted")
    val interviewed = optional("interviewed")
    if (admitted != null) {
        require(interviewed == null || admitted <= interviewed)
        require(score == null || score.count <= admitted)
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
        optString("format").ifBlank { null }, optString("rule").ifBlank { null }, score, published)
}

data class HistoryKey(val school: String, val dept: String, val code: String, val mode: String)

fun readHistory(context: Context): Map<HistoryKey, List<Admission>> {
    val rows = JSONArray(context.assets.open("admissions.json").bufferedReader().use { it.readText() })
    return rows.objects().groupBy({
        HistoryKey(it.field("school"), it.field("dept"), it.field("code"), it.field("mode"))
    }, { it.admission() })
}

fun Program.withHistory(history: Map<HistoryKey, List<Admission>>): Program {
    val bundled = history[HistoryKey(school, dept, code, mode)].orEmpty().filter { it.year <= year }
    val records = (admissions + bundled).distinctBy { it.year to it.scope }.sortedByDescending { it.year }
    return copy(admissions = records)
}
