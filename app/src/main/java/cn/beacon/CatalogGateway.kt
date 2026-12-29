package cn.beacon

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

//草稿不落库；须向用户展示前后差异与来源，审核后提交
class CatalogDraft internal constructor(
    val original: Entry?,
    val proposed: Entry
) {
    val before get() = original?.let { JSONObject(it.json).program() }
    val after get() = JSONObject(proposed.json).program()
}

internal class CatalogGateway(private val db: Catalog) {
    fun search(filter: ProgramFilter) = db.index().search(filter)

    suspend fun read(id: String): Program? = withContext(Dispatchers.IO) {
        db.entries().get(id)?.let { JSONObject(it.json).program() }
    }

    internal fun validate(raw: String): List<Entry> {
        require(raw.length <= 8 * 1024 * 1024)
        val pack = JSONArray(raw).objects().map { Entry(it.program().id, it.toString()) }
        require(pack.isNotEmpty() && pack.distinctBy { it.id }.size == pack.size)
        return pack
    }

    //新项目须完整记录；补充只合并显式字段，保留其他年份历史
    suspend fun prepare(id: String, fields: String): CatalogDraft = withContext(Dispatchers.IO) {
        require(fields.length <= 1024 * 1024) { "字段内容过长" }
        val old = db.entries().get(id)
        val target = old?.let { JSONObject(it.json) } ?: JSONObject()
        val patch = JSONObject(fields)
        val keys = patch.keys().asSequence().toSet()
        val allowed = setOf("school", "area", "year", "dept", "college", "code", "name", "degree", "mode", "plan",
            "planScope", "tracks", "catalogUrl", "planUrl", "lines", "admissions")
        require(keys.isNotEmpty() && keys.all { it in allowed }) {
            "不支持的字段：${keys.filterNot { it in allowed }.joinToString()}"
        }
        if (old == null) {
            val required = listOf("school", "area", "year", "dept", "college", "code", "name", "degree",
                "mode", "plan", "tracks", "lines", "catalogUrl", "planUrl")
            val missing = required.filterNot { it in keys }
            require(missing.isEmpty()) { "新项目缺少字段：${missing.joinToString()}" }
        }
        if ("plan" in keys || "planScope" in keys) patch.source("planUrl")
        if (keys.any { it !in setOf("lines", "admissions", "plan", "planScope", "planUrl") })
            patch.source("catalogUrl")
        for (key in keys) {
            if (key == "lines" || key == "admissions") {
                val incoming = patch.getJSONArray(key).objects()
                if (incoming.isEmpty()) {
                    val existing = target.optJSONArray(key)
                    require(existing == null || existing.length() == 0) { "$key 不能传空数组覆盖已有记录" }
                    target.put(key, JSONArray())
                    continue
                }
                fun identity(row: JSONObject) = row.getInt("year") to
                    if (key == "admissions") row.getString("scope") else ""
                val incomingKeys = incoming.map(::identity).toSet()
                val preserved = target.optJSONArray(key)?.objects().orEmpty().filter { identity(it) !in incomingKeys }
                target.put(key, JSONArray(preserved + incoming))
            } else target.put(key, patch.get(key))
        }
        val value = target.program()
        require(value.id == id) { "项目 ID 不匹配，期望 $id，实际为 ${value.id}" }
        require(value.mode in setOf("全日制", "非全日制")) { "mode 必须是 全日制 或 非全日制" }
        require(value.code.matches(Regex("[0-9A-Z]{6}"))) { "code 必须是 6 位专业代码" }
        CatalogDraft(old, Entry(id, target.toString()))
    }

    internal fun revalidate(original: Entry?, id: String, rawJson: String): CatalogDraft {
        require(rawJson.length <= 1024 * 1024) { "草稿内容过长" }
        val obj = JSONObject(rawJson)
        val value = obj.program()
        require(value.id == id) { "项目 ID 必须保持为 $id" }
        require(value.mode in setOf("全日制", "非全日制") && value.code.matches(Regex("[0-9A-Z]{6}"))) {
            "mode 必须是 全日制/非全日制，code 必须是 6 位专业代码"
        }
        return CatalogDraft(original, Entry(id, obj.toString()))
    }

    suspend fun commitReviewed(draft: CatalogDraft) = withContext(Dispatchers.IO) {
        db.runInTransaction {
            check(db.entries().get(draft.proposed.id) == draft.original) { "数据已更新，请重新核对" }
            db.store(listOf(draft.proposed), Origin.REVIEWED)
        }
    }
}
