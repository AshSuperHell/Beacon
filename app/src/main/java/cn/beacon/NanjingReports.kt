package cn.beacon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal val reportUrls = linkedMapOf(
    2026 to "https://yzb.njupt.edu.cn/2026/0529/c7813a302875/page.htm",
    2025 to "https://yzb.njupt.edu.cn/2025/0526/c7813a284312/page.htm",
    2024 to "https://yzb.njupt.edu.cn/2024/0622/c7813a269521/page.htm",
    2023 to "https://yzb.njupt.edu.cn/2023/0901/c7813a269522/page.htm",
    2022 to "https://yzb.njupt.edu.cn/2022/0614/c7813a222915/page.htm"
)

//院系代码多次变动，按院系名和已知改名映射
private fun department(name: String): String? = when (name.substringBefore('/')) {
    "通信与信息工程学院" -> "001"
    "电子与光学工程学院" -> "002"
    "集成电路科学与工程学院" -> "003"
    "计算机学院" -> "004"
    "自动化学院" -> "005"
    "人工智能学院" -> "006"
    "材料科学与工程学院", "信息材料与纳米技术研究院" -> "007"
    "化学与生命科学学院" -> "008"
    "物联网学院" -> "009"
    "理学院" -> "010"
    "现代邮政学院" -> "011"
    "传媒与艺术学院", "数字媒体与艺术设计学院" -> "012"
    "管理学院" -> "013"
    "经济学院" -> "014"
    "马克思主义学院" -> "015"
    "社会与人口学院" -> "016"
    "外国语学院" -> "017"
    "教育科学与技术学院" -> "018"
    "欧洲塞浦路斯学院" -> "019"
    "国科大联培专项", "南京邮电大学-中国科学院大学南京学院联合培养“卓越研究生”专项计划" -> "020"
    "信科联培专项", "中信科联培专项", "中国信科联培专项" -> "022"
    else -> null
}

private data class ReportRow(
    val college: String, val code: String, val subject: String, val mode: String,
    val applied: Int, val national: Int, val cutoff: Int, val recommended: Int,
    val veterans: Int, val exempt: Int?, val enrolled: Int
)

private fun parseReport(year: Int, doc: Document): List<ReportRow> {
    val trs = doc.select("table").single { table ->
        val header = table.selectFirst("tr")?.text().orEmpty().filterNot { it.isWhitespace() }
        header.contains("报名人数") && header.contains("录取人数") && header.contains("专业代码")
    }.select("tr")
    val width = when (year) { 2022 -> 14; 2026 -> 13; else -> 12 }
    val spans = IntArray(width)
    val cells = Array(width) { "" }
    val rows = mutableListOf<ReportRow>()
    for (tr in trs.drop(if (year == 2022) 2 else 1)) {
        val td = tr.select("td")
        val values = td.map { it.text().filterNot(Char::isWhitespace) }
        if (values.any { it.startsWith("合计") }) {
            val totals = values.takeLast(if (year == 2026 || year == 2022) 7 else 6)
            require(rows.size >= 50 && spans.all { it == 0 })
            require(rows.sumOf { it.applied } == totals[0].toInt())
            require(rows.sumOf { it.national } == totals[1].toInt())
            require(rows.sumOf { it.enrolled } == totals.last().toInt())
            require(rows.sumOf { it.recommended } == totals[if (year == 2022) 4 else 3].toInt())
            require(rows.sumOf { it.veterans } == totals[if (year == 2022) 5 else 4].toInt())
            if (year == 2026) require(rows.sumOf { it.exempt!! } == totals[5].toInt())
            return rows
        }
        var i = 0
        for (col in cells.indices) {
            if (spans[col] == 0) {
                val span = td[i].attr("rowspan").ifEmpty { "1" }.toInt()
                require(span in 1..100)
                spans[col] = span
                cells[col] = values[i++]
            }
            spans[col]--
        }
        require(i == td.size)
        val c = cells.toMutableList()
        if (year == 2022) {
            c.removeAt(9) //单科线列
            c.removeAt(5) //研究方向列
        }
        val mode = c[if (year == 2023) 4 else 5]
        require(mode in setOf("全日制", "非全日制") && c[2].matches(Regex("[A-Z0-9]{6}")))
        fun count(k: Int) = c[k].ifEmpty { "0" }.toInt().also { require(it in 0..100000) }
        rows += ReportRow(c[1], c[2], c[3], mode, count(6), count(7),
            c[8].toInt().also { require(it in 100..500) }, count(9), count(10),
            if (year == 2026) count(11) else null, count(c.lastIndex))
    }
    error("Missing report totals")
}

internal fun Catalog.mergeReport(year: Int, doc: Document, origin: Origin): String {
    val url = reportUrls.getValue(year)
    val index = parseReport(year, doc).groupBy { Triple(department(it.college), it.code, it.mode) }
    val changes = mutableListOf<Entry>()
    var matched = 0
    for (entry in entries().school("2027|$NJUPT|%")) {
        val json = JSONObject(entry.json)
        val p = json.program()
        val old = json.optJSONArray("admissions")?.objects().orEmpty()
        val previous = old.find { it.getString("url") == url }
        val rows = index[Triple(p.dept, p.code, p.mode)]
        if (rows == null) {
            require(previous == null)
            continue
        }
        if (old.any { it.getInt("year") == year && it.getString("scope") == "全口径" && it.getString("url") != url }) continue
        require(rows.distinctBy { it.subject }.size == rows.size)
        if (rows.size > 1) require(p.dept == "020" && p.code == "085400" || p.dept == "017" && p.code == "055100")
        val groups = JSONArray()
        if (rows.size > 1) rows.forEach {
            groups.put(JSONObject().put("label", it.subject).put("cutoff", it.cutoff))
        }
        val stats = JSONObject().put("year", year).put("scope", "全口径").put("url", url)
            .put("applicants", rows.sumOf { it.applied }).put("admitted", rows.sumOf { it.enrolled })
            .put("recommended", rows.sumOf { it.recommended }).put("national", rows.sumOf { it.national })
            .put("veterans", rows.sumOf { it.veterans }).put("college", rows.first().college)
            .put("groups", groups)
        if (year == 2026) stats.put("exempt", rows.sumOf { it.exempt!! })
        val lines = json.getJSONArray("lines").objects()
        val current = lines.find { it.getInt("year") == year }
        //专项复试线公告更精确，优先采用
        if (rows.size == 1 && (current == null || current.getString("url") == url)) {
            val line = JSONObject().put("year", year).put("label", "专业线")
                .put("total", rows.single().cutoff).put("papers", "详见原表及当年公告").put("url", url)
            if (current?.toString() != line.toString()) json.put("lines", JSONArray(lines.filter { it !== current }).put(line))
        }
        if (previous?.toString() != stats.toString()) json.put("admissions", JSONArray(old.filter { it !== previous }).put(stats))
        json.program()
        matched++
        if (entry.json != json.toString()) changes += Entry(entry.id, json.toString())
    }
    require(matched >= 25)
    store(changes, origin)
    return "核对 $matched 个项目，更新 ${changes.size} 个项目"
}

internal fun Catalog.seedReports(context: Context) {
    val key = "bundled:reports:1"
    if (updates().get(key) != null) return
    val pages = reportUrls.keys.associateWith { year ->
        context.assets.open("njupt-$year.html").bufferedReader().use { Jsoup.parse(it.readText()) }
    }
    runInTransaction {
        if (updates().get(key) == null) {
            pages.forEach { (year, doc) -> mergeReport(year, doc, Origin.BUNDLED) }
            updates().put(UpdateRecord(key))
        }
    }
}
