package cn.beacon

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document

internal const val CATALOG_URL = "https://yzb.sjtu.edu.cn/post/3772"
internal const val PLAN_URL = "https://yzb.sjtu.edu.cn/post/3808"
private val whitespace = Regex("[\\s\\u00a0\\u3000]+")
private val codePattern = Regex("[0-9A-Z]{6}")
private val deptPattern = Regex("[0-9]{3}")

// Expand the university's merged cells before matching departments to programs.
private fun Document.tableRows(header: List<String>): List<List<String>> {
    val table = select("table").first { table ->
        table.selectFirst("tr")?.select("td,th")?.map { it.text().replace(whitespace, "") } == header
    }
    val remaining = IntArray(header.size)
    val values = MutableList(header.size) { "" }
    return table.select("tr").drop(1).map { row ->
        val cells = row.select("td,th").iterator()
        for (i in header.indices) {
            if (remaining[i] == 0) {
                val cell = cells.next()
                require(cell.attr("colspan").ifBlank { "1" } == "1")
                remaining[i] = cell.attr("rowspan").ifBlank { "1" }.toInt()
                require(remaining[i] > 0)
                values[i] = cell.text().replace(whitespace, "")
            }
            remaining[i]--
        }
        require(!cells.hasNext())
        values.toList()
    }.also { require(remaining.all { count -> count == 0 }) }
}

internal fun parsePrograms(directory: Document, plans: Document): List<JSONObject> {
    require(directory.title().contains("上海交通大学2027年硕士研究生招生专业目录"))
    require(plans.title().contains("上海交通大学2027年全日制硕士研究生统考分专业招生计划"))
    val tracks = directory.tableRows(listOf("院系代码名称", "招生计划", "专业", "研究方向", "学习方式", "考试科目", "备注"))
        .filter { row ->
            row[4] == "(1)全日制" && listOf("推免", "单考", "单独考试").none { it in row[3] || it in row[5] }
        }
        .groupBy { it[0].take(3) to it[2].take(6) }
    val rows = plans.tableRows(listOf("院系代码", "院系名称", "专业代码", "专业名称", "统考招生计划"))
    return rows.map { (dept, college, code, name, count) ->
        require(dept.matches(deptPattern) && code.matches(codePattern))
        val options = tracks.getValue(dept to code).map { row ->
            JSONObject().put("name", row[3]).put("exam", row[5]).put("note", row[6])
        }
        JSONObject().put("school", "上海交通大学").put("area", "上海").put("year", 2027)
            .put("dept", dept).put("college", college).put("code", code).put("name", name)
            .put("degree", if (code[2] in "56") "专硕" else "学硕").put("mode", "全日制")
            .put("plan", count.toInt()).put("tracks", JSONArray(options)).put("lines", JSONArray())
            .put("catalogUrl", CATALOG_URL).put("planUrl", PLAN_URL)
    }
}

// Called inside the same Room transaction as the successful check record.
internal fun Catalog.mergePrograms(rows: List<JSONObject>): String {
    val old = entries().sjtu().associateBy { it.id }
    val fresh = rows.associateBy { it.program().id }
    require(fresh.size == rows.size && fresh.isNotEmpty())
    // A truncated table or a change to a program identifier needs review.
    require(old.values.filter { JSONObject(it.json).optString("planUrl") == PLAN_URL }.all { it.id in fresh })
    val changed = fresh.mapNotNull { (id, row) ->
        val prior = old[id]?.let { JSONObject(it.json) }
        if (prior != null) {
            val fields = listOf("name", "college", "plan", "tracks", "catalogUrl", "planUrl")
            if (fields.all { prior.opt(it)?.toString() == row.get(it).toString() }) return@mapNotNull null
            for (key in fields) prior.put(key, row.get(key))
        }
        Entry(id, (prior ?: row).toString())
    }
    if (changed.isNotEmpty()) entries().put(changed)
    return "已核对 ${rows.size} 个项目，" + if (changed.isEmpty()) "没有变化" else "更新 ${changed.size} 个"
}

internal fun parseNotices(page: Document, url: String): String {
    val schoolId = Regex("schId-(\\d+)").find(url)!!.groupValues[1]
    require(page.selectFirst(".yz-sch-header-con .name a")?.attr("href")?.contains("schId-$schoolId.") == true)
    val table = page.select("table.ch-table").first { it.select("th").any { th -> th.text() == "发布时间" } }
    val links = table.select("a[href^=/sch/viewBulletin--]")
    require(links.isNotEmpty() || table.select("tbody").text().let { it.isBlank() || "暂无" in it })
    val notices = links.map { link ->
        val path = link.attr("href")
        require(path.startsWith("/sch/viewBulletin--") && "schId-$schoolId," in path)
        val title = link.text()
        require(title.isNotBlank())
        JSONObject().put("title", title).put("url", "https://yz.chsi.com.cn$path")
            .put("date", link.closest("tr")?.select("td")?.last()?.text().orEmpty())
    }
    return JSONArray(notices).toString()
}
