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
            "totalPlan", "recommendedPlan", "planNote", "planEstimated", "tracks", "catalogUrl", "planUrl", "lines", "admissions")
        require(keys.isNotEmpty() && keys.all { it in allowed }) {
            "不支持的字段：${keys.filterNot { it in allowed }.joinToString()}（planScope 已废弃）"
        }
        if (old == null) {
            val required = listOf("school", "area", "year", "dept", "college", "code", "name", "degree",
                "mode", "tracks", "lines", "catalogUrl", "planUrl")
            val missing = required.filterNot { it in keys }
            require(missing.isEmpty()) { "新项目缺少字段：${missing.joinToString()}" }
        }
        for (key in keys) {
            if (key == "lines" || key == "admissions") {
                val incoming = patch.getJSONArray(key).objects()
                if (incoming.isEmpty()) {
                    val existing = target.optJSONArray(key)
                    require(existing == null || existing.length() == 0) { "$key 不能传空数组覆盖已有记录" }
                    target.put(key, JSONArray())
                    continue
                }
                fun identity(row: JSONObject) = if (key == "admissions") {
                    row.getInt("year") to row.getString("scope")
                } else {
                    row.getInt("year") to row.optString("label", "校线").ifBlank { "校线" }
                }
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

    //手动管理与接口共用：完整 JSON 校验、处理改 ID、同步索引；originalId 为 null 表示新增
    suspend fun saveProgram(originalId: String?, rawJson: String, expectedOriginal: Entry? = null): Entry = withContext(Dispatchers.IO) {
        require(rawJson.length <= 1024 * 1024) { "草稿内容过长" }
        val obj = JSONObject(rawJson)
        val value = obj.program()
        require(value.mode in setOf("全日制", "非全日制") && value.code.matches(Regex("[0-9A-Z]{6}"))) {
            "mode 必须是 全日制/非全日制，code 必须是 6 位专业代码"
        }
        val entry = Entry(value.id, obj.toString())
        db.runInTransaction {
            if (originalId == null) {
                require(db.entries().get(value.id) == null) { "该项目已存在：${value.id}" }
            } else {
                val current = db.entries().get(originalId) ?: throw IllegalStateException("原项目已不存在：$originalId")
                if (expectedOriginal != null) check(current == expectedOriginal) { "原记录已变化，请重新打开编辑" }
                if (originalId != value.id) {
                    require(db.entries().get(value.id) == null) { "目标项目 ID 已被占用：${value.id}" }
                    db.removeEntry(originalId)
                }
            }
            db.store(listOf(entry), Origin.REVIEWED)
        }
        entry
    }

    suspend fun deleteProgram(id: String, expectedOriginal: Entry? = null): Boolean = withContext(Dispatchers.IO) {
        var deleted = false
        db.runInTransaction {
            val current = db.entries().get(id)
            if (current != null) {
                if (expectedOriginal != null) check(current == expectedOriginal) { "原记录已变化，请重新确认" }
                db.removeEntry(id)
                deleted = true
            }
        }
        deleted
    }

    fun validateSchoolProfile(row: SchoolProfileRow, logoExists: (String) -> Boolean): SchoolProfileRow {
        require(row.school.isNotBlank()) { "school 不能为空" }
        require(row.tier.isBlank() || row.tier in setOf("985", "211", "双非", "其他单位")) { "tier 必须是 985、211、双非、其他单位 之一" }
        require(row.website.isBlank() || row.website.startsWith("https://") || row.website.startsWith("http://")) { "website 必须是 http/https 链接" }
        if (row.logo.isNotBlank() && !row.logo.startsWith("https://") && !row.logo.startsWith("http://")) {
            require(logoExists(row.logo)) { "logo 必须是 http/https 链接或应用空间内已存在的图片相对路径" }
        }
        return row
    }

    fun schoolProfileJson(row: SchoolProfileRow): String = JSONObject().apply {
        put("school", row.school)
        put("area", row.area)
        put("city", row.city)
        put("owner", row.owner)
        put("tier", row.tier)
        put("subjects", row.subjects)
        put("identifier", row.identifier)
        put("website", row.website)
        put("logo", row.logo)
    }.toString(2)

    fun parseSchoolProfileJson(json: String, logoExists: (String) -> Boolean): SchoolProfileRow {
        val obj = JSONObject(json)
        val row = SchoolProfileRow(
            obj.getString("school").trim(), obj.optString("area").trim(), obj.optString("city").trim(),
            obj.optString("owner").trim(), obj.optString("tier").trim(), obj.optString("subjects").trim(),
            obj.optString("identifier").trim(), obj.optString("website").trim(), obj.optString("logo").trim(),
            System.currentTimeMillis(),
        )
        return validateSchoolProfile(row, logoExists)
    }

    suspend fun saveSchoolProfile(row: SchoolProfileRow, logoExists: (String) -> Boolean): SchoolProfileRow {
        val saved = validateSchoolProfile(row, logoExists).copy(updatedAt = System.currentTimeMillis())
        withContext(Dispatchers.IO) { db.schoolProfiles().put(saved) }
        return saved
    }

    suspend fun saveSchoolProfileJson(json: String, logoExists: (String) -> Boolean): SchoolProfileRow {
        val row = parseSchoolProfileJson(json, logoExists)
        withContext(Dispatchers.IO) { db.schoolProfiles().put(row) }
        return row
    }

    suspend fun deleteSchoolProfile(school: String): Boolean = withContext(Dispatchers.IO) {
        val existing = db.schoolProfiles().get(school.trim()) ?: return@withContext false
        db.schoolProfiles().delete(existing.school)
        true
    }
}
