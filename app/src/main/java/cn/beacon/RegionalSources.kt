package cn.beacon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document

const val HDU = "杭州电子科技大学"
const val NJUPT = "南京邮电大学"
val aliases = mapOf(HDU to "杭电", NJUPT to "南邮", "上海交通大学" to "上海交大")

enum class CutoffSource(val school: String, val url: String, val asset: String) {
    Hangzhou(HDU, "https://grs.hdu.edu.cn/2026/0324/c13270a290580/page.htm", "hdu.json"),
    Nanjing(NJUPT, "https://yzb.njupt.edu.cn/2026/0319/c7797a298050/page.htm", "njupt.json");

    fun refresh(db: Catalog, doc: Document): String {
        val rows = doc.select(".wp_articlecontent tr").map { row ->
            row.select("td").map { cell -> cell.text().filterNot { it.isWhitespace() } }
        }.filter { it.size >= 5 }
        return merge(db, rows)
    }

    fun seed(db: Catalog, context: Context) {
        val data = JSONArray(context.assets.open(asset).bufferedReader().use { it.readText() })
        merge(db, List(data.length()) { i ->
            val row = data.getJSONArray(i)
            List(row.length()) { row.getString(it) }
        })
    }

    private data class Key(val department: String, val code: String, val mode: String)

    // The Nanjing table uses names instead of department IDs. Only map known renames.
    private fun department(name: String) = name.removePrefix("柔性电子全国重点实验室/")
        .replace("南邮欧洲塞浦路斯学院", "南京邮电大学欧洲塞浦路斯学院")
        .replace("“卓越研究生”", "").replace("“卓越工程师”", "")

    private fun merge(db: Catalog, rows: List<List<String>>): String {
        val hdu = this == Hangzhou
        require(rows.first().containsAll(listOf("专业代码", "学习方式", "总分")))
        val count = if (hdu) 8 else 5
        val indexed = mutableMapOf<Key, JSONObject>()
        var dept = ""
        for (row in rows.drop(1)) {
            if (row.size == count + (if (hdu) 2 else 1)) dept = department(row.first())
            else require(row.size == count)
            val cells = row.takeLast(count)
            require(dept.isNotBlank() && cells[0].matches(Regex("[0-9A-Z]{6}")))
            // Two distinct direction thresholds exist here. Neither applies to the whole program.
            if (!hdu && dept.contains("中国科学院大学南京学院") && cells[0] == "085400") continue
            val total = cells[4].toInt()
            require(total in 100..500)
            val papers = if (hdu) {
                require(cells[5].toInt() in 1..100 && cells[6].toInt() in 1..300)
                "${cells[5]} / ${cells[6]}"
            } else "按国家 A 类线"
            for (mode in cells[3].split('，', '、', ',')) {
                require(mode == "全日制" || mode == "非全日制")
                val line = JSONObject().put("year", 2026).put("url", url)
                    .put("total", total).put("papers", papers).put("label", "专业线")
                require(indexed.put(Key(dept, cells[0], mode), line) == null)
            }
        }
        val changed = mutableListOf<Entry>()
        var matched = 0
        for (entry in db.entries().school("2027|$school|%")) {
            val json = JSONObject(entry.json)
            val p = json.program()
            val key = Key(if (hdu) p.dept else department(p.college), p.code, p.mode)
            val old = json.getJSONArray("lines").objects()
            val existing = old.find { it.getInt("year") == 2026 }
            if (existing != null && existing.getString("url") != url) continue
            val line = indexed[key]
            if (line == null) {
                require(existing == null)
                continue
            }
            matched++
            if (existing?.toString() == line.toString()) continue
            json.put("lines", JSONArray(old.filter { it.getInt("year") != 2026 }).put(line))
            changed += Entry(entry.id, json.toString())
        }
        require(matched >= 50)
        if (changed.isNotEmpty()) db.entries().put(changed)
        return "核对 $matched 个项目，更新 ${changed.size} 条专业复试线"
    }
}

fun Catalog.seedRegional(context: Context) {
    val version = "bundled:east:1"
    runInTransaction {
        if (updates().get(version) == null) {
            load(context.assets.open("east.json"), seed = true)
            CutoffSource.entries.forEach { it.seed(this, context) }
            updates().put(UpdateRecord(version))
        }
    }
}
