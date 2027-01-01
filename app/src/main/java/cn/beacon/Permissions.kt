package cn.beacon

enum class PermissionEffect { ALLOW, ASK, DENY }

data class PermissionRequest(val action: String, val resource: String)

data class PermissionRule(val action: String, val resource: String, val effect: PermissionEffect)

object BeaconPermissions {
    //后匹配规则覆盖前规则；写/删数据库（招生目录、院校校情）需要审批
    val rules = listOf(
        PermissionRule("*", "*", PermissionEffect.ALLOW),
        PermissionRule("catalog", "program:*", PermissionEffect.ASK),
        PermissionRule("school", "school:*", PermissionEffect.ASK),
    )

    fun evaluate(request: PermissionRequest): PermissionEffect =
        rules.lastOrNull { matches(it.action, request.action) && matches(it.resource, request.resource) }?.effect
            ?: PermissionEffect.ALLOW

    private fun matches(pattern: String, value: String): Boolean {
        val regex = buildString {
            append('^')
            for (ch in pattern) when (ch) {
                '*' -> append(".*")
                '?' -> append('.')
                else -> append(Regex.escape(ch.toString()))
            }
            append('$')
        }
        return Regex(regex, RegexOption.IGNORE_CASE).matches(value)
    }

    fun label(action: String): String = when (action) {
        "read" -> "读取"
        "websearch" -> "联网搜索"
        "webfetch" -> "联网读取"
        "write" -> "写入文件"
        "delete" -> "删除文件"
        "catalog" -> "写入/删除招生目录"
        "school" -> "写入/删除院校校情"
        "favorite" -> "修改收藏"
        "note" -> "修改备注"
        else -> action
    }
}
