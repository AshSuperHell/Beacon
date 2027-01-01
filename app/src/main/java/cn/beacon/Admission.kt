package cn.beacon

import org.json.JSONObject

data class GroupLine(val label: String, val cutoff: Int, val plan: Int?)
data class ScoreSummary(val count: Int, val min: Int, val q1: Double, val median: Double,
                        val q3: Double, val max: Int, val mean: Double?)
data class Band(val start: Int, val selected: Int, val total: Int?)
data class TransferSource(val code: String, val count: Int)

internal fun Double.pretty() = toString().removeSuffix(".0")
internal fun percent(n: Int?, total: Int?): String? =
    if (n == null || total == null || total <= 0 || n !in 0..total) null else "%.1f%%".format(100.0 * n / total)

//admitted 只存统考实际录取（不含推免）；含推免总数不要写进 admitted
data class Admission(
    val year: Int, val scope: String, val url: String,
    val groups: List<GroupLine>,
    val applicants: Int?, val interviewed: Int?, val admitted: Int?, val recommended: Int?,
    val pass: Int?, val initialWeight: Int?, val format: String?, val rule: String?,
    val scores: ScoreSummary?, val bands: List<Band> = emptyList(),
    val sources: List<TransferSource> = emptyList(),
)

private fun JSONObject.optional(key: String, range: IntRange = 0..1000000) =
    if (!has(key) || isNull(key)) null else number(key, range)

internal fun JSONObject.admission(): Admission {
    val groups = optJSONArray("groups")?.objects().orEmpty().map {
        GroupLine(it.field("label"), it.number("cutoff", 0..500), it.optional("plan"))
    }
    val score = optJSONObject("scores")?.let { row ->
        val values = listOf("min", "q1", "median", "q3", "max").map { (row.get(it) as Number).toDouble() }
        require(values == values.sorted() && values.all { it in 0.0..500.0 }) { "scores 分数须满足 min<=q1<=median<=q3<=max 且在 0..500" }
        val mean = if (row.isNull("mean")) null else row.getDouble("mean").also { require(it in values.first()..values.last()) }
        ScoreSummary(row.number("count", 1..100000), row.number("min", 0..500), values[1], values[2],
            values[3], row.number("max", 0..500), mean)
    }
    val admitted = optional("admitted")
    val interviewed = optional("interviewed")
    if (admitted != null) {
        require(interviewed == null || admitted <= interviewed) { "admitted 不能大于 interviewed" }
        require(score == null || score.count <= admitted) { "scores.count 不能大于统考录取人数 admitted" }
    }
    val bands = optJSONArray("bands")?.objects().orEmpty().map { b ->
        val start = b.number("start", 0..500)
        val selected = b.number("selected", 0..100000)
        val total = b.optional("total", 0..1000000)
        require(start % 10 == 0 && (total == null || selected <= total)) { "bands 分数段起点须为 10 的倍数且录取数不超过进面数" }
        Band(start, selected, total)
    }.sortedBy { it.start }
    if (bands.isNotEmpty()) {
        require(bands.size <= 51 && bands.distinctBy { it.start }.size == bands.size) { "bands 分数段不能重复且最多 51 段" }
    }
    //一志愿报考单位代码（准考证号前5位）聚合，禁止存姓名或完整考号
    val sources = optJSONArray("sources")?.objects().orEmpty().map { s ->
        val code = s.field("code")
        require(code.matches(Regex("\\d{5}"))) { "sources.code 必须是 5 位数字单位代码" }
        TransferSource(code, s.number("count", 1..100000))
    }.sortedByDescending { it.count }
    require(sources.size <= 500 && sources.distinctBy { it.code }.size == sources.size) { "sources 代码不能重复且数量不能超过 500" }
    return Admission(
        number("year", 1990..2100), field("scope"), source("url"), groups,
        optional("applicants"), interviewed, admitted, optional("recommended"),
        optional("pass", 0..1000), optional("initialWeight", 0..100),
        optString("format").ifBlank { null }, optString("rule").ifBlank { null }, score, bands, sources,
    )
}
