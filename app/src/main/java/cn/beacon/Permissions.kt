package cn.beacon

enum class PermissionEffect { ALLOW, ASK, DENY }

data class PermissionRequest(val action: String, val resource: String)

data class PermissionRule(val action: String, val resource: String, val effect: PermissionEffect)

object BeaconPermissions {
    //后匹配规则覆盖前规则，默认询问；读取放行，所有写入按动作和资源分别审批
    val rules = listOf(
        PermissionRule("*", "*", PermissionEffect.ASK),
        PermissionRule("read", "*", PermissionEffect.ALLOW),
        PermissionRule("webfetch", "*", PermissionEffect.ASK),
        PermissionRule("write", "workspace:*", PermissionEffect.ASK),
        PermissionRule("delete", "workspace:*", PermissionEffect.ASK),
        PermissionRule("catalog", "program:*", PermissionEffect.ASK),
        PermissionRule("document", "library:*", PermissionEffect.ASK),
        PermissionRule("favorite", "program:*", PermissionEffect.ASK),
        PermissionRule("compare", "program:*", PermissionEffect.ASK),
        PermissionRule("note", "program:*", PermissionEffect.ASK),
    )

    fun evaluate(request: PermissionRequest): PermissionEffect =
        rules.lastOrNull { matches(it.action, request.action) && matches(it.resource, request.resource) }?.effect
            ?: PermissionEffect.ASK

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
        "webfetch" -> "联网读取"
        "write" -> "写入文件"
        "delete" -> "删除文件"
        "catalog" -> "写入招生目录"
        "document" -> "写入资料库"
        "favorite" -> "修改收藏"
        "compare" -> "修改对比"
        "note" -> "修改备注"
        else -> action
    }
}
