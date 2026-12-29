package cn.beacon

import com.google.adk.kt.agents.Instruction
import com.google.adk.kt.agents.LlmAgent
import com.google.adk.kt.agents.RunConfig
import com.google.adk.kt.agents.ToolExecutionMode
import com.google.adk.kt.events.Event
import com.google.adk.kt.events.ToolConfirmation
import com.google.adk.kt.models.openai.ChatCompletions
import com.google.adk.kt.runners.InMemoryRunner
import com.google.adk.kt.sessions.SessionKey
import com.google.adk.kt.tools.BaseTool
import com.google.adk.kt.tools.ToolContext
import com.google.adk.kt.types.Content
import com.google.adk.kt.types.FunctionCall
import com.google.adk.kt.types.FunctionDeclaration
import com.google.adk.kt.types.FunctionResponse
import com.google.adk.kt.types.GenerateContentConfig
import com.google.adk.kt.types.HttpOptions
import com.google.adk.kt.types.Part
import com.google.adk.kt.types.Role
import com.google.adk.kt.types.Schema
import com.google.adk.kt.types.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

private const val APP_NAME = "beacon"
private const val USER_ID = "local"
private const val AGENT_NAME = "beacon"
private const val MAX_LLM_CALLS = 24

private val SYSTEM_PROMPT = """
你是 Beacon 的考研数据助手，运行在一个安卓应用里。你的职责是：
1. 查询本机的院校与专业数据：招生目录、研究方向、考试科目、招生计划、复试线、报录统计。
2. 联网获取用户需要的高校资料：抓取用户给出的网页，保存原文到资料库，并提炼关键信息。
3. 整理用户提供的文本：从导入的 txt 中提取院校、专业、分数、时间等信息，形成清单或对比表。
4. 修改用户数据：收藏、对比清单、备注（必要时也可以查询当前状态）。

规则：
- 院校、专业、分数、人数、链接只能来自工具返回结果。不要凭记忆补全，也不要编造数字或网址；查不到就说“本机资料未收录”。
- 回答里给出项目 ID（形如 2027|学校|院系|代码|学习方式），方便用户在专业详情里定位。
- 修改收藏/对比/备注前先确认项目存在，调用工具后用结果向用户复述已完成的变更。对比最多 4 项。
- 联网抓取只在用户给出链接、要求获取某校官网公告/资料，或补充已有来源时使用 fetch_web_page；不要猜测或拼接未验证的网址。需要跟进页面里的链接时只能使用工具返回的链接。
- fetch_web_page 只是联网读取，不写资料库；需要保存原文时再调用 save_document 申请写入。读取和写入是分开的权限，不要假装已经保存。
- 联网发现的新招生项目或更新，用 prepare_program 提交；项目 ID、专业代码、来源链接和字段校验都以工具返回为准，不确定的字段不要编造。
- webfetch、save_document、write_workspace_file、delete_workspace_file、set_favorite、set_compare、set_note、prepare_program 需要按动作和资源分别审批；审批卡片会暂停本轮执行，等待用户批准或拒绝。不要把审批说成已经完成，也不要在被拒绝后重复调用同一操作。
- 审批通过后工具返回的结果才是真实结果；prepare_program 审批卡片允许用户手动修改 JSON，最终写入内容以审批返回为准。
- 应用空间用于保存中间文件和导入文件。需要沉淀临时内容时用 write_workspace_file 写入文本文件，用 delete_workspace_file 删除；两者需要审批。查看已有文件用 list_workspace_files / read_workspace_file。
- 应用空间只能使用相对路径，不要访问应用空间以外的位置；用户导入的 txt 也已经先保存到应用空间，read_imported_file 会优先读取它。
- 用户可能一次导入多个文本文件，每个文件都有独立 ID；先调用 read_imported_file 读取需要的内容再处理，长文件分段读取，不要假设内容。
- 只讨论考研、院校专业和本应用数据；无关请求简短拒绝。
- 用简体中文，回答简洁，句子完整。不要写“不是 X 而是 Y”，不要堆 emoji，不要编造来源。
- 回答使用 Markdown：可用标题、列表、粗体、表格和代码块，保持结构清晰但不堆砌符号；链接使用 [文字](https://...) 格式。
- 一次回答里控制工具调用次数：整理多个项目时先批量检索，只对真正需要的项目读取详情；步骤过多会中断。
- 数据口径：内置目录为 2027 年；杭电、南邮专业复试线为 2026 年；南邮报录统计覆盖 2022–2026 年；杭电录取分数含士兵计划。
- 本机院校与专业列表完全来自数据库实际收录项目；没有收录的学校不要假装能查到。
""".trimIndent()

//每个对话一个 Agent。ADK 会话只存内存，会话 ID 用对话 ID，重启时用 AgentHistory 回灌
internal class BeaconAgent(
    private val lib: Library,
    private val conversationId: String,
    private val modelId: String,
) {
    private val runner: InMemoryRunner

    init {
        require(conversationId.isNotBlank()) { "对话 ID 为空" }
        require(modelId.isNotBlank()) { "还没有可用模型，请到设置刷新模型列表" }
        val apiKey = lib.apiKey.trim()
        require(apiKey.isNotBlank()) { "还没有配置 DeepSeek 密钥" }
        val model = ChatCompletions(
            name = modelId,
            apiKey = apiKey,
            httpOptions = HttpOptions(
                baseUrl = lib.apiBaseUrl.trim().ifBlank { "https://api.deepseek.com" },
                timeout = 180.seconds,
            ),
        )
        val agent = LlmAgent(
            name = AGENT_NAME,
            model = model,
            description = "Beacon 考研数据助手",
            instruction = Instruction(SYSTEM_PROMPT),
            generateContentConfig = GenerateContentConfig(temperature = 0.25f),
            tools = listOf(
                SearchPrograms(lib),
                GetProgram(lib),
                ListSchools(lib),
                GetSchool(lib),
                ListSaved(lib),
                ListCompared(lib),
                SetFavorite(lib),
                SetCompare(lib),
                SetNote(lib),
                FetchWebPage(lib),
                SaveDocument(lib),
                ListDocuments(lib),
                ReadDocument(lib),
                PrepareProgram(lib),
                ListWorkspaceFiles(lib),
                ReadWorkspaceFile(lib),
                WriteWorkspaceFile(lib),
                DeleteWorkspaceFile(lib),
                ReadImportedFile(lib, conversationId),
                ListImportedFiles(lib, conversationId),
            ),
        )
        runner = InMemoryRunner(agent = agent, appName = APP_NAME)
    }

    suspend fun run(input: String): String {
        seedSession()
        var message = Content.fromText(Role.USER, input)
        repeat(8) {
            val result = runTurn(message)
            val confirmations = result.second
            if (confirmations.isEmpty()) return result.first
            val parts = confirmations.map { call ->
                val approval = parseApproval(call, conversationId)
                val decision = lib.requestApproval(approval)
                confirmationResponse(call, decision)
            }
            message = Content(role = Role.USER, parts = parts)
        }
        return "本轮审批次数过多，已中断。"
    }

    private suspend fun runTurn(message: Content): Pair<String, List<FunctionCall>> {
        var answer = ""
        val confirmations = mutableListOf<FunctionCall>()
        runner.runAsync(
            userId = USER_ID,
            sessionId = conversationId,
            newMessage = message,
            runConfig = RunConfig(maxLlmCalls = MAX_LLM_CALLS, toolExecutionMode = ToolExecutionMode.SEQUENTIAL),
        ).collect { event ->
            val requests = event.functionCalls().filter { it.name == FunctionCall.REQUEST_CONFIRMATION_FUNCTION_CALL_NAME }
            if (requests.isNotEmpty()) {
                requests.forEach { call -> if (confirmations.none { it.id == call.id }) confirmations += call }
                withContext(Dispatchers.Main) { lib.agentPhase = "等待审批" }
            } else {
                val call = event.functionCalls().firstOrNull()
                if (call != null) {
                    withContext(Dispatchers.Main) { lib.agentPhase = toolLabel(call.name) }
                } else if (event.functionResponses().isNotEmpty()) {
                    withContext(Dispatchers.Main) { lib.agentPhase = "整理查询结果" }
                }
            }
            val text = event.contentText().trim()
            if (event.author != Role.USER && event.isFinalResponse && text.isNotEmpty()) answer = text
        }
        return answer to confirmations
    }

    //会话为空时回放历史问答
    private suspend fun seedSession() {
        val key = SessionKey(APP_NAME, USER_ID, conversationId)
        val service = runner.sessionService
        val session = service.getSession(key) ?: service.createSession(key)
        if (session.events.isNotEmpty()) return
        for (row in lib.chat.history(conversationId)) {
            val user = row.role == "user"
            service.appendEvent(
                session,
                Event(
                    author = if (user) Role.USER else AGENT_NAME,
                    content = Content.fromText(if (user) Role.USER else Role.MODEL, row.text),
                ),
            )
        }
    }

    fun close() {
        runCatching { runner.close() }
    }
}

private fun parseApproval(call: FunctionCall, conversationId: String): PendingApproval {
    val originalMap = call.args["originalFunctionCall"] as? Map<*, *>
    val tool = (originalMap?.get("name") as? String) ?: "tool"
    val confirmation = call.args["toolConfirmation"] as? Map<*, *>
    val payloadMap = (confirmation?.get("payload") as? Map<*, *>)
        ?.entries?.associate { it.key.toString() to it.value }.orEmpty()
    val hint = confirmation?.get("hint") as? String
        ?: payloadMap["hint"] as? String ?: ""
    val editable = (payloadMap["editableJson"] as? String)?.takeIf { it.isNotBlank() }
    val programId = (payloadMap["programId"] as? String)?.takeIf { it.isNotBlank() }
    val originalJson = (payloadMap["originalJson"] as? String)?.takeIf { it.isNotBlank() }
    val permissions = (payloadMap["permissions"] as? List<*>)?.mapNotNull { entry ->
        val map = entry as? Map<*, *> ?: return@mapNotNull null
        val action = map["action"] as? String ?: return@mapNotNull null
        val resource = map["resource"] as? String ?: ""
        PermissionRequest(action, resource)
    }.orEmpty()
    return PendingApproval(
        conversationId = conversationId,
        callId = call.id.orEmpty(),
        tool = tool,
        title = payloadMap["title"] as? String ?: toolLabel(tool),
        summary = payloadMap["summary"] as? String ?: toolLabel(tool),
        detail = payloadMap["detail"] as? String ?: "",
        hint = hint.ifBlank { "是否允许执行该操作？" },
        permissions = permissions,
        payload = payloadMap,
        editableJson = editable,
        programId = programId,
        originalJson = originalJson,
    )
}

private fun confirmationResponse(call: FunctionCall, decision: ApprovalDecision): Part {
    val response = mapOf(
        "confirmed" to decision.approved,
        "payload" to decision.payload,
        "hint" to decision.hint,
    )
    return Part(
        functionResponse = FunctionResponse(
            name = FunctionCall.REQUEST_CONFIRMATION_FUNCTION_CALL_NAME,
            response = response,
            id = call.id.orEmpty(),
        )
    )
}

private fun toolLabel(name: String) = when (name) {
    "search_programs" -> "检索专业库"
    "get_program" -> "读取项目详情"
    "list_schools" -> "查询已收录院校"
    "get_school" -> "读取院校信息"
    "list_saved" -> "读取收藏"
    "list_compared" -> "读取对比清单"
    "set_favorite" -> "更新收藏"
    "set_compare" -> "更新对比清单"
    "set_note" -> "写入备注"
    "fetch_web_page" -> "联网读取网页"
    "save_document" -> "保存资料库原文并等待审批"
    "list_documents" -> "查看资料库"
    "read_document" -> "读取已保存网页"
    "prepare_program" -> "申请写入并等待审批"
    "list_workspace_files" -> "查看应用空间"
    "read_workspace_file" -> "读取应用空间文件"
    "write_workspace_file" -> "写入应用空间并等待审批"
    "delete_workspace_file" -> "删除应用空间文件并等待审批"
    "read_imported_file" -> "读取导入文件"
    "list_imported_files" -> "查看导入文件"
    else -> name
}

private fun brief(p: Program) =
    "${p.id}｜${p.school}｜${p.code} ${p.name}｜${p.degree}/${p.mode}｜计划 ${p.plan} 人｜${p.college}"

private fun detail(p: Program, lib: Library): String = buildString {
    appendLine("项目 ID：${p.id}")
    appendLine("学校：${p.school}（${p.area}）")
    appendLine("院系：${p.dept} ${p.college}")
    appendLine("专业：${p.code} ${p.name}，${p.degree}，${p.mode}，${p.year} 年")
    appendLine("计划：${p.plan} 人（${p.planLabel}）")
    val tracks = p.tracks.take(8)
    appendLine("研究方向 ${p.tracks.size} 个：")
    tracks.forEach { track ->
        appendLine("- ${track.name}｜初试 ${track.exam}${if (track.note.isBlank()) "" else "｜${track.note}"}")
    }
    if (p.tracks.size > tracks.size) appendLine("- 其余 ${p.tracks.size - tracks.size} 个方向略")
    if (p.lines.isNotEmpty()) {
        appendLine("复试线：")
        p.lines.takeLast(6).forEach { line ->
            appendLine("- ${line.year} 年${line.label} ${line.total} 分（单科 ${line.papers}）${line.url}")
        }
    } else appendLine("复试线：本机未收录")
    val admissions = p.admissions.filter { it.hasStats }.take(3)
    if (admissions.isEmpty()) appendLine("录取统计：本机未收录")
    admissions.forEach { a ->
        appendLine(
            "${a.year} 年 ${a.scope}：报考 ${a.applicants ?: "—"}，录取 ${a.admitted ?: "—"}，" +
                "推免 ${a.recommended ?: "—"}，最低分 ${a.low ?: "—"}，平均分 ${a.average?.pretty() ?: "—"}，" +
                "最高分 ${a.high ?: "—"}｜${a.url}"
        )
    }
    appendLine("收藏：${if (p.id in lib.saved) "是" else "否"}；对比：${if (p.id in lib.compared) "是" else "否"}")
    val note = lib.note(p.id)
    if (note.isNotBlank()) appendLine("备注：$note")
    appendLine("目录：${p.catalogUrl}")
    appendLine("计划：${p.planUrl}")
}

//ADK 工具

private fun objectSchema(
    vararg properties: Pair<String, Schema>,
    required: List<String> = emptyList(),
) = Schema(
    type = Type.OBJECT,
    properties = properties.toMap(),
    required = required.ifEmpty { null },
)

private fun textSchema(description: String) = Schema(type = Type.STRING, description = description)

private fun intSchema(description: String) = Schema(type = Type.INTEGER, description = description)

private fun boolSchema(description: String) = Schema(type = Type.BOOLEAN, description = description)

private fun Map<String, Any?>.stringArg(key: String) = (this[key] as? String)?.trim().orEmpty()

private fun Map<String, Any?>.intArg(key: String, fallback: Int) =
    (this[key] as? Number)?.toInt() ?: fallback

private fun Map<String, Any?>.boolArg(key: String) = this[key] as? Boolean ?: false

private fun Map<String, Any?>.jsonArg(key: String): String = when (val value = this[key]) {
    is String -> value
    is Map<*, *> -> org.json.JSONObject().also { obj ->
        value.forEach { (k, v) -> if (k != null && v != null) obj.put(k.toString(), v) }
    }.toString()
    else -> ""
}

private data class ApprovalSpec(
    val title: String,
    val summary: String,
    val detail: String = "",
    val hint: String = "是否允许执行该操作？",
    val editableJson: String? = null,
    val data: Map<String, String> = emptyMap(),
)

private abstract class BeaconTool(
    name: String,
    description: String,
) : BaseTool(name, description) {
    abstract val parameters: Schema

    override fun declaration(): FunctionDeclaration =
        FunctionDeclaration(name = name, description = description, parameters = parameters)

    protected open suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>): List<PermissionRequest> =
        emptyList()

    protected open suspend fun approvalSpec(context: ToolContext, args: Map<String, Any?>): ApprovalSpec =
        ApprovalSpec(title = toolLabel(name), summary = toolLabel(name))

    override suspend fun run(context: ToolContext, args: Map<String, Any?>): Any {
        val checks = try {
            permissionRequests(context, args)
        } catch (e: Exception) {
            return "无法执行：${e.message ?: "参数校验失败"}"
        }
        val effects = checks.map { it to BeaconPermissions.evaluate(it) }
        effects.firstOrNull { it.second == PermissionEffect.DENY }?.let { (request) ->
            return "权限被拒绝：${BeaconPermissions.label(request.action)}（${request.resource}）"
        }
        val asks = effects.filter { it.second == PermissionEffect.ASK }.map { it.first }.distinct()
        if (asks.isEmpty()) return execute(args)
        val confirmation = context.toolConfirmation
        if (confirmation == null) {
            val spec = try {
                approvalSpec(context, args)
            } catch (e: Exception) {
                return "无法执行：${e.message ?: "参数校验失败"}"
            }
            val payload = mapOf(
                "title" to spec.title,
                "summary" to spec.summary,
                "detail" to spec.detail,
                "hint" to spec.hint,
                "editableJson" to (spec.editableJson ?: ""),
                "programId" to (spec.data["programId"] ?: ""),
                "originalJson" to (spec.data["originalJson"] ?: ""),
                "permissions" to asks.map { mapOf("action" to it.action, "resource" to it.resource) },
            )
            context.requestConfirmation(hint = spec.hint, payload = payload)
            context.actions.skipSummarization = true
            return mapOf("error" to "该工具正在等待用户审批，尚未执行。")
        }
        if (!confirmation.confirmed) return "用户拒绝了这次操作，未执行。"
        return executeApproved(confirmation, args)
    }

    protected open suspend fun executeApproved(confirmation: ToolConfirmation, args: Map<String, Any?>): String =
        execute(args)

    abstract suspend fun execute(args: Map<String, Any?>): String
}

private class SearchPrograms(private val lib: Library) : BeaconTool(
    name = "search_programs",
    description = "检索本机收录的招生项目。可按关键词（专业名称、代码、院系、方向）、学位类型、学习方式、学校筛选，也可只看初试含 408 的项目。",
) {
    override val parameters = objectSchema(
        "text" to textSchema("关键词，多个词用空格分隔；可留空"),
        "degree" to textSchema("学位类型：学硕 或 专硕；留空不限"),
        "mode" to textSchema("学习方式：全日制 或 非全日制；留空不限"),
        "school" to textSchema("学校全名，例如 上海交通大学；留空不限"),
        "only_408" to boolSchema("true 表示只返回初试科目含 408 的项目"),
        "limit" to intSchema("最多返回多少条，1 到 30，默认 15"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "programs"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val rows = lib.db.gateway.search(
            ProgramFilter(
                text = args.stringArg("text"),
                degree = args.stringArg("degree"),
                mode = args.stringArg("mode"),
                school = args.stringArg("school"),
                only408 = args.boolArg("only_408"),
            )
        ).first()
        if (rows.isEmpty()) return "没有匹配的项目。可以换关键词、去掉筛选条件，或提醒用户本机尚未收录该校。"
        val byId = lib.programs.associateBy { it.id }
        val picks = rows.mapNotNull { byId[it.id] }.take(args.intArg("limit", 15).coerceIn(1, 30))
        return buildString {
            appendLine("共 ${rows.size} 个匹配项目，显示 ${picks.size} 个：")
            picks.forEach { appendLine(brief(it)) }
        }
    }
}

private class GetProgram(private val lib: Library) : BeaconTool(
    name = "get_program",
    description = "按项目 ID 读取一个招生项目的完整信息：方向、考试科目、复试线、录取统计、收藏与备注。",
) {
    override val parameters = objectSchema(
        "program_id" to textSchema("项目 ID，例如 2027|上海交通大学|033|085400|全日制"),
        required = listOf("program_id"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "program:${args.stringArg("program_id")}"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val id = args.stringArg("program_id")
        val p = lib.programs.firstOrNull { it.id == id }
            ?: return "没有找到项目 $id。可以先用 search_programs 检索。"
        return detail(p, lib)
    }
}

private class ListSchools(private val lib: Library) : BeaconTool(
    name = "list_schools",
    description = "浏览本机数据库已收录招生项目的院校，可按校名、省市、简称或建设学科搜索，并显示每校已收录的项目数。",
) {
    override val parameters = objectSchema(
        "query" to textSchema("搜索词，可留空"),
        "limit" to intSchema("最多返回多少所，1 到 40，默认 20"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "schools"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val counts = lib.programs.groupingBy { it.school }.eachCount()
        val words = args.stringArg("query").split(Regex("\\s+")).filter(String::isNotEmpty)
        val rows = lib.schools.filter { school -> words.all { school.search.contains(it, true) } }
            .sortedWith(compareByDescending<School> { counts[it.name] ?: 0 }.thenBy { it.name })
        if (rows.isEmpty()) return "数据库还没有匹配的已收录院校。"
        val limit = args.intArg("limit", 20).coerceIn(1, 40)
        return buildString {
            appendLine("共 ${rows.size} 所匹配院校，显示 ${minOf(rows.size, limit)} 所：")
            rows.take(limit).forEach { school ->
                appendLine("${school.name}｜${school.location}｜${school.description}｜收录 ${counts[school.name] ?: 0} 个项目")
            }
        }
    }
}

private class GetSchool(private val lib: Library) : BeaconTool(
    name = "get_school",
    description = "读取一所学校的概况和已收录项目，按院系列出专业、学位、学习方式与计划。",
) {
    override val parameters = objectSchema(
        "school" to textSchema("学校全名，例如 杭州电子科技大学"),
        required = listOf("school"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "school:${args.stringArg("school")}"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val name = args.stringArg("school")
        val meta = lib.schools.firstOrNull { it.name == name || it.name.contains(name) }
            ?: return "本机数据库没有收录 $name，可让用户提供官网链接后用 fetch_web_page 获取。"
        val programs = lib.programs.filter { it.school == meta.name }
        return buildString {
            appendLine("${meta.name}｜${meta.location}｜${meta.description}")
            if (meta.owner.isNotBlank()) appendLine("主管部门：${meta.owner}")
            if (meta.subjects.isNotBlank()) appendLine("建设学科：${meta.subjects}")
            if (programs.isEmpty()) {
                appendLine("本机尚未收录该校招生项目。")
                return@buildString
            }
            val latest = programs.maxOf { it.year }
            val recent = programs.filter { it.year == latest }
            appendLine("收录 ${programs.size} 个项目，最新 $latest 年 ${recent.size} 个。")
            programs.groupBy { it.college }.forEach { (college, list) ->
                appendLine("【$college】")
                list.take(30).forEach { appendLine(brief(it)) }
            }
        }
    }
}

private class ListSaved(private val lib: Library) : BeaconTool(
    name = "list_saved",
    description = "列出用户收藏的项目和备注。",
) {
    override val parameters = objectSchema()

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "preferences:saved"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val picks = lib.programs.filter { it.id in lib.saved }
        if (picks.isEmpty()) return "收藏为空。"
        return buildString {
            appendLine("收藏 ${picks.size} 个项目：")
            picks.forEach { p ->
                val note = lib.note(p.id)
                appendLine(brief(p) + if (note.isBlank()) "" else "｜备注：$note")
            }
        }
    }
}

private class ListCompared(private val lib: Library) : BeaconTool(
    name = "list_compared",
    description = "列出当前对比清单（最多 4 个项目）。",
) {
    override val parameters = objectSchema()

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "preferences:compare"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val picks = lib.programs.filter { it.id in lib.compared }
        if (picks.isEmpty()) return "对比清单为空。"
        return buildString {
            appendLine("对比清单 ${picks.size} 个项目：")
            picks.forEach { appendLine(brief(it)) }
        }
    }
}

private class SetFavorite(private val lib: Library) : BeaconTool(
    name = "set_favorite",
    description = "把项目加入或移出收藏。",
) {
    override val parameters = objectSchema(
        "program_id" to textSchema("项目 ID"),
        "favorite" to boolSchema("true 表示收藏，false 表示取消收藏"),
        required = listOf("program_id", "favorite"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("favorite", "program:${args.stringArg("program_id")}"))

    override suspend fun approvalSpec(context: ToolContext, args: Map<String, Any?>): ApprovalSpec {
        val id = args.stringArg("program_id")
        val p = lib.programs.firstOrNull { it.id == id } ?: throw IllegalArgumentException("没有找到项目 $id")
        val favorite = args.boolArg("favorite")
        return ApprovalSpec(
            title = if (favorite) "收藏项目" else "取消收藏",
            summary = "${p.school} ${p.name}（${p.code}）",
            detail = "项目 ID：${p.id}\n当前状态：${if (p.id in lib.saved) "已收藏" else "未收藏"}",
            hint = "是否允许修改收藏？",
        )
    }

    override suspend fun execute(args: Map<String, Any?>): String {
        val id = args.stringArg("program_id")
        val p = lib.programs.firstOrNull { it.id == id } ?: return "没有找到项目 $id。"
        val favorite = args.boolArg("favorite")
        withContext(Dispatchers.Main) { lib.setSaved(p.id, favorite) }
        return if (favorite) "已收藏 ${p.name}（${p.school}）。" else "已取消收藏 ${p.name}。"
    }
}

private class SetCompare(private val lib: Library) : BeaconTool(
    name = "set_compare",
    description = "把项目加入或移出对比清单，最多 4 项。",
) {
    override val parameters = objectSchema(
        "program_id" to textSchema("项目 ID"),
        "compare" to boolSchema("true 表示加入对比，false 表示移出"),
        required = listOf("program_id", "compare"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("compare", "program:${args.stringArg("program_id")}"))

    override suspend fun approvalSpec(context: ToolContext, args: Map<String, Any?>): ApprovalSpec {
        val id = args.stringArg("program_id")
        val p = lib.programs.firstOrNull { it.id == id } ?: throw IllegalArgumentException("没有找到项目 $id")
        val compare = args.boolArg("compare")
        if (compare && p.id !in lib.compared && lib.compared.size >= 4) {
            throw IllegalArgumentException("最多对比 4 个项目，请先移除一个")
        }
        return ApprovalSpec(
            title = if (compare) "加入对比" else "移出对比",
            summary = "${p.school} ${p.name}（${p.code}）",
            detail = "项目 ID：${p.id}\n当前对比数量：${lib.compared.size} / 4",
            hint = "是否允许修改对比清单？",
        )
    }

    override suspend fun execute(args: Map<String, Any?>): String {
        val id = args.stringArg("program_id")
        val p = lib.programs.firstOrNull { it.id == id } ?: return "没有找到项目 $id。"
        val compare = args.boolArg("compare")
        val error = withContext(Dispatchers.Main) { lib.setCompared(p.id, compare) }
        if (error != null) return error
        return if (compare) "已加入对比：${p.name}（${p.school}）。" else "已移出对比：${p.name}。"
    }
}

private class SetNote(private val lib: Library) : BeaconTool(
    name = "set_note",
    description = "写入或清空项目备注（最多 500 字）。",
) {
    override val parameters = objectSchema(
        "program_id" to textSchema("项目 ID"),
        "note" to textSchema("备注内容；空字符串表示清空"),
        required = listOf("program_id"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("note", "program:${args.stringArg("program_id")}"))

    override suspend fun approvalSpec(context: ToolContext, args: Map<String, Any?>): ApprovalSpec {
        val id = args.stringArg("program_id")
        val p = lib.programs.firstOrNull { it.id == id } ?: throw IllegalArgumentException("没有找到项目 $id")
        val note = args.stringArg("note")
        require(note.length <= 500) { "备注最多 500 字，当前 ${note.length} 字" }
        return ApprovalSpec(
            title = if (note.isBlank()) "清空备注" else "写入备注",
            summary = "${p.school} ${p.name}（${p.code}）",
            detail = if (note.isBlank()) "备注将清空。" else "备注内容：\n$note",
            hint = "是否允许修改项目备注？",
        )
    }

    override suspend fun execute(args: Map<String, Any?>): String {
        val id = args.stringArg("program_id")
        val p = lib.programs.firstOrNull { it.id == id } ?: return "没有找到项目 $id。"
        val note = args.stringArg("note")
        if (note.length > 500) return "备注最多 500 字，当前 ${note.length} 字。"
        withContext(Dispatchers.Main) { lib.writeNote(p.id, note) }
        return if (note.isBlank()) "已清空 ${p.name} 的备注。" else "已保存 ${p.name} 的备注。"
    }
}

private class FetchWebPage(private val lib: Library) : BeaconTool(
    name = "fetch_web_page",
    description = "联网读取一个 https 网页，返回标题、正文预览和页面链接；不写入资料库，保存原文需另调 save_document。",
) {
    override val parameters = objectSchema(
        "url" to textSchema("要抓取的 https 网页地址"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("webfetch", args.stringArg("url")))

    override suspend fun approvalSpec(context: ToolContext, args: Map<String, Any?>): ApprovalSpec {
        val url = args.stringArg("url")
        require(url.isNotBlank()) { "缺少 url" }
        val uri = java.net.URI(url)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) { "只支持访问 https 网页" }
        return ApprovalSpec(
            title = "联网读取网页",
            summary = url,
            detail = "仅联网读取页面内容，不写入资料库。\n链接：$url",
            hint = "是否允许联网读取这个网页？",
        )
    }

    override suspend fun execute(args: Map<String, Any?>): String {
        val url = args.stringArg("url")
        if (url.isBlank()) return "缺少 url。"
        val page = try {
            fetchWebPage(url)
        } catch (e: Exception) {
            return "抓取失败：${e.message ?: "网络或网页异常"}"
        }
        lib.cacheFetched(page)
        return buildString {
            appendLine("已联网读取：${page.title}")
            appendLine("链接：${page.url}")
            appendLine("正文预览：")
            append(page.text.take(6000))
            if (page.text.length > 6000) append("\n（内容较长，可调用 save_document 保存后分段读取，或分段抓取后处理）")
            if (page.links.isNotEmpty()) {
                append("\n页面内 https 链接（需要时可继续抓取）：")
                page.links.forEach { (label, link) -> append("\n- $label｜$link") }
            }
            append("\n\n原文尚未保存到资料库；如需保存，请调用 save_document(url, school, category)。")
        }
    }
}

private class SaveDocument(private val lib: Library) : BeaconTool(
    name = "save_document",
    description = "把 fetch_web_page 已读取的网页原文保存到本机资料库，需要用户审批。",
) {
    override val parameters = objectSchema(
        "url" to textSchema("已抓取网页的完整链接"),
        "school" to textSchema("所属学校全名，可为空"),
        "category" to textSchema("资料分类，如 院校公告、招生目录、招生计划、复试分数线、报录统计、网页资料；可留空"),
        required = listOf("url"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("document", "library:${args.stringArg("url")}"))

    override suspend fun approvalSpec(context: ToolContext, args: Map<String, Any?>): ApprovalSpec {
        val url = args.stringArg("url")
        val page = lib.cachedFetched(url) ?: throw IllegalArgumentException("没有该网页的临时读取结果，请先用 fetch_web_page 读取")
        val school = args.stringArg("school")
        val category = args.stringArg("category").ifBlank { if (school.isBlank()) "网页资料" else "院校公告" }
        val existed = lib.documents.any { it.url == page.url }
        val detail = buildString {
            appendLine("链接：${page.url}")
            appendLine("标题：${page.title}")
            appendLine("学校：${school.ifBlank { "未指定" }}")
            appendLine("分类：$category")
            appendLine("正文：${page.text.length} 字")
            appendLine("动作：${if (existed) "覆盖已有资料" else "新增资料"}")
        }.trim()
        return ApprovalSpec(
            title = if (existed) "覆盖资料库原文" else "保存网页原文到资料库",
            summary = page.title.ifBlank { page.url },
            detail = detail,
            hint = "是否允许把这篇网页原文写入本机资料库？",
        )
    }

    override suspend fun execute(args: Map<String, Any?>): String {
        val url = args.stringArg("url")
        val page = lib.cachedFetched(url)
            ?: return "没有可保存的网页，请先用 fetch_web_page 读取该链接。"
        val school = args.stringArg("school")
        val category = args.stringArg("category").ifBlank { if (school.isBlank()) "网页资料" else "院校公告" }
        val doc = SavedDocument(
            url = page.url,
            title = page.title,
            text = page.text,
            school = school,
            category = category,
            fetchedAt = System.currentTimeMillis(),
        )
        lib.db.documents().put(doc)
        return "已保存到资料库：${doc.title}\n链接：${doc.url}\n分类：${doc.school.ifBlank { "未指定学校" }} / ${doc.category}，正文 ${doc.text.length} 字"
    }
}

private class ListDocuments(private val lib: Library) : BeaconTool(
    name = "list_documents",
    description = "查看本机资料库已保存的网页与公告，可按关键词或学校筛选。",
) {
    override val parameters = objectSchema(
        "query" to textSchema("关键词，可留空"),
        "school" to textSchema("学校全名，可留空"),
        "limit" to intSchema("最多返回多少条，1 到 30，默认 12"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "library"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val school = args.stringArg("school")
        val query = args.stringArg("query")
        val limit = args.intArg("limit", 12).coerceIn(1, 30)
        val rows = if (school.isNotBlank() && query.isBlank()) {
            lib.db.documents().bySchool(school)
        } else {
            lib.db.documents().search(query, 120)
        }.filter { school.isBlank() || it.school == school || it.text.contains(school) }.take(limit)
        if (rows.isEmpty()) return "资料库里没有匹配的已保存网页。共已保存 ${lib.documents.size} 份。"
        return buildString {
            appendLine("共保存 ${lib.documents.size} 份资料，显示 ${rows.size} 份：")
            rows.forEach { d ->
                appendLine("《${d.title}》｜${d.school.ifBlank { "未标注学校" }}｜${d.category}｜${d.text.length} 字｜${d.url}")
            }
        }
    }
}

private class ReadDocument(private val lib: Library) : BeaconTool(
    name = "read_document",
    description = "按已保存网页的 url 分段读取资料库里的正文。",
) {
    override val parameters = objectSchema(
        "url" to textSchema("已保存网页的完整链接"),
        "offset" to intSchema("从第几个字符开始，默认 0"),
        "length" to intSchema("读取多少字符，100 到 8000，默认 4000"),
        required = listOf("url"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "library:${args.stringArg("url")}"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val url = args.stringArg("url")
        val doc = lib.db.documents().get(url) ?: return "资料库里没有 $url，请先用 fetch_web_page 读取并用 save_document 保存。"
        val start = args.intArg("offset", 0).coerceIn(0, doc.text.length)
        val size = args.intArg("length", 4000).coerceIn(100, 8000)
        val end = minOf(doc.text.length, start + size)
        return buildString {
            appendLine("《${doc.title}》第 $start–$end 字，共 ${doc.text.length} 字：" +
                if (end < doc.text.length) "后面还有内容。" else "已到结尾。")
            append(doc.text.substring(start, end))
        }
    }
}

private class PrepareProgram(private val lib: Library) : BeaconTool(
    name = "prepare_program",
    description = "校验并申请写入招生项目；会先在对话内弹出审批卡片，用户可查看来源、手动修改 JSON 并确认后才写入数据库。",
) {
    override val parameters = objectSchema(
        "program_id" to textSchema("项目 ID，形如 2027|学校|院系代码|专业代码|全日制"),
        "fields" to textSchema("JSON 对象字符串，只包含字段：school、area、year、dept、college、code、name、degree（专硕/学硕）、mode（全日制/非全日制）、plan、planScope、tracks（每项含 name、exam）、catalogUrl、planUrl；lines、admissions 可选，可为空数组"),
        required = listOf("program_id", "fields"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("catalog", "program:${args.stringArg("program_id")}"))

    override suspend fun approvalSpec(context: ToolContext, args: Map<String, Any?>): ApprovalSpec {
        val id = args.stringArg("program_id")
        val fields = args.jsonArg("fields")
        require(id.isNotBlank() && fields.isNotBlank()) { "缺少 program_id 或 fields" }
        val draft = lib.db.gateway.prepare(id, fields)
        val after = draft.after
        val detail = buildString {
            appendLine("项目 ID：$id")
            appendLine("原记录：${draft.before?.let(::brief) ?: "无"}")
            appendLine("拟写入：${brief(after)}")
            appendLine("招生计划：${after.plan} 人（${after.planLabel}）")
            appendLine("研究方向 ${after.tracks.size} 个，复试线 ${after.lines.size} 条，录取统计 ${after.admissions.size} 条")
            appendLine("目录来源：${after.catalogUrl}")
            appendLine("计划来源：${after.planUrl}")
        }.trim()
        return ApprovalSpec(
            title = if (draft.original == null) "新增招生项目" else "更新招生项目",
            summary = "${after.school} ${after.code} ${after.name}（${after.degree}/${after.mode}）",
            detail = detail,
            hint = "是否允许将这份内容写入本地招生目录？",
            editableJson = draft.proposed.json,
            data = mapOf("programId" to id, "originalJson" to draft.original?.json.orEmpty()),
        )
    }

    override suspend fun execute(args: Map<String, Any?>): String {
        val id = args.stringArg("program_id")
        val fields = args.jsonArg("fields")
        val draft = lib.db.gateway.prepare(id, fields)
        return try {
            lib.db.gateway.commitReviewed(draft)
            "已写入本地数据库：${brief(draft.after)}"
        } catch (e: Exception) {
            "写入失败：${e.message ?: "数据已变化，请重新生成草稿"}"
        }
    }

    override suspend fun executeApproved(confirmation: ToolConfirmation, args: Map<String, Any?>): String {
        val payload = confirmation.payload as? Map<*, *> ?: return "缺少审批内容。"
        val id = (payload["programId"] as? String)?.trim().orEmpty().ifBlank { args.stringArg("program_id") }
        val raw = (payload["editableJson"] as? String)?.trim().orEmpty().ifBlank { args.jsonArg("fields") }
        val originalJson = (payload["originalJson"] as? String).orEmpty()
        if (id.isBlank() || raw.isBlank()) return "缺少项目 ID 或字段内容。"
        val original = originalJson.takeIf { it.isNotBlank() }?.let { Entry(id, it) }
        val draft = try {
            lib.db.gateway.revalidate(original, id, raw)
        } catch (e: Exception) {
            return "写入失败：${e.message ?: "字段校验失败"}"
        }
        return try {
            lib.db.gateway.commitReviewed(draft)
            "已写入本地数据库：${brief(draft.after)}"
        } catch (e: Exception) {
            "写入失败：${e.message ?: "数据已变化，请重新生成草稿"}"
        }
    }
}

private class ListWorkspaceFiles(private val lib: Library) : BeaconTool(
    name = "list_workspace_files",
    description = "查看应用空间里的文件，可按路径关键词筛选，返回相对路径、大小和修改时间。",
) {
    override val parameters = objectSchema(
        "query" to textSchema("路径关键词，可留空"),
        "limit" to intSchema("最多返回多少条，1 到 100，默认 50"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "workspace"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val query = args.stringArg("query")
        val limit = args.intArg("limit", 50).coerceIn(1, 100)
        val rows = lib.workspace.list().filter { query.isBlank() || it.path.contains(query, true) }
        if (rows.isEmpty()) return if (query.isBlank()) "应用空间是空的。" else "应用空间没有匹配“$query”的文件。"
        val format = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        return buildString {
            appendLine("应用空间共 ${lib.workspace.list().size} 个文件，显示 ${minOf(rows.size, limit)} 个：")
            rows.take(limit).forEach { file ->
                appendLine("${file.path}｜${file.size} 字节｜${format.format(Date(file.modified))}")
            }
        }
    }
}

private class ReadWorkspaceFile(private val lib: Library) : BeaconTool(
    name = "read_workspace_file",
    description = "按应用空间相对路径分段读取文本文件。",
) {
    override val parameters = objectSchema(
        "path" to textSchema("应用空间内的相对路径，例如 notes/plan.md"),
        "offset" to intSchema("从第几个字符开始，默认 0"),
        "length" to intSchema("读取多少字符，100 到 8000，默认 4000"),
        required = listOf("path"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "workspace:${args.stringArg("path")}"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val path = try {
            lib.workspace.normalizePath(args.stringArg("path"))
        } catch (e: Exception) {
            return "路径不合法：${e.message ?: "请使用应用空间内的相对路径"}"
        }
        val text = lib.workspace.readText(path)
            ?: return "应用空间没有文件 $path。可以先用 list_workspace_files 查看。"
        val start = args.intArg("offset", 0).coerceIn(0, text.length)
        val size = args.intArg("length", 4000).coerceIn(100, 8000)
        val end = minOf(text.length, start + size)
        return buildString {
            appendLine("《$path》第 $start–$end 字，共 ${text.length} 字：" +
                if (end < text.length) "后面还有内容。" else "已到结尾。")
            append(text.substring(start, end))
        }
    }
}

private class WriteWorkspaceFile(private val lib: Library) : BeaconTool(
    name = "write_workspace_file",
    description = "在应用空间写入 UTF-8 文本文件（新建或覆盖），需要用户审批。",
) {
    override val parameters = objectSchema(
        "path" to textSchema("应用空间内的相对路径，例如 notes/analysis.md"),
        "content" to textSchema("要写入的完整文本内容，最多 512KB"),
        required = listOf("path", "content"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("write", "workspace:${args.stringArg("path")}"))

    override suspend fun approvalSpec(context: ToolContext, args: Map<String, Any?>): ApprovalSpec {
        val path = lib.workspace.normalizePath(args.stringArg("path"))
        val content = (args["content"] as? String).orEmpty()
        require(content.length <= 512 * 1024) { "文件内容超过 512KB 上限" }
        val existed = lib.workspace.exists(path)
        val detail = buildString {
            appendLine("动作：${if (existed) "覆盖已有文件" else "新建文件"}")
            appendLine("大小：${content.length} 字，${content.toByteArray(Charsets.UTF_8).size} 字节")
            if (content.isNotBlank()) {
                appendLine("内容预览：")
                append(content.take(600))
                if (content.length > 600) append("…")
            }
        }.trim()
        return ApprovalSpec(
            title = if (existed) "覆盖应用空间文件" else "新建应用空间文件",
            summary = path,
            detail = detail,
            hint = "是否允许写入应用空间？",
        )
    }

    override suspend fun execute(args: Map<String, Any?>): String {
        val path = args.stringArg("path")
        val content = (args["content"] as? String).orEmpty()
        val saved = try {
            lib.workspace.writeText(path, content)
        } catch (e: Exception) {
            return "写入失败：${e.message ?: "路径或内容不合法"}"
        }
        withContext(Dispatchers.Main) { lib.refreshWorkspace() }
        return "已写入应用空间：$saved（${content.length} 字）"
    }
}

private class DeleteWorkspaceFile(private val lib: Library) : BeaconTool(
    name = "delete_workspace_file",
    description = "删除应用空间里的文件，需要用户审批。",
) {
    override val parameters = objectSchema(
        "path" to textSchema("应用空间内的相对路径"),
        required = listOf("path"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("delete", "workspace:${args.stringArg("path")}"))

    override suspend fun approvalSpec(context: ToolContext, args: Map<String, Any?>): ApprovalSpec {
        val path = lib.workspace.normalizePath(args.stringArg("path"))
        require(lib.workspace.exists(path)) { "应用空间没有文件 $path" }
        return ApprovalSpec(
            title = "删除应用空间文件",
            summary = path,
            detail = "路径：$path\n大小：${lib.workspace.size(path)} 字节",
            hint = "是否允许删除应用空间中的这个文件？",
        )
    }

    override suspend fun execute(args: Map<String, Any?>): String {
        val path = try {
            lib.workspace.normalizePath(args.stringArg("path"))
        } catch (e: Exception) {
            return "删除失败：${e.message ?: "路径不合法"}"
        }
        if (!lib.workspace.delete(path)) return "删除失败：应用空间没有文件 $path"
        withContext(Dispatchers.Main) { lib.refreshWorkspace() }
        return "已删除应用空间文件：$path"
    }
}

private class ReadImportedFile(
    private val lib: Library,
    private val conversationId: String,
) : BeaconTool(
    name = "read_imported_file",
    description = "按文件 ID 分段读取用户在本对话导入的 txt 正文。",
) {
    override val parameters = objectSchema(
        "file_id" to textSchema("文件 ID，可由 list_imported_files 获取"),
        "offset" to intSchema("从第几个字符开始，默认 0"),
        "length" to intSchema("读取多少字符，100 到 6000，默认 4000"),
        required = listOf("file_id"),
    )

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "import:$conversationId:${args.stringArg("file_id")}"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val fileId = args.stringArg("file_id")
        val file = lib.chat.file(fileId) ?: return "没有找到文件 $fileId。"
        if (file.conversationId != conversationId) return "该文件不属于当前对话。"
        val text = file.workspacePath.takeIf { it.isNotBlank() }?.let { lib.workspace.readText(it) } ?: file.text
        val start = args.intArg("offset", 0).coerceIn(0, text.length)
        val size = args.intArg("length", 4000).coerceIn(100, 6000)
        val end = minOf(text.length, start + size)
        val body = text.substring(start, end)
        val source = if (file.workspacePath.isNotBlank()) "（应用空间：${file.workspacePath}）" else ""
        val tail = if (end < text.length) "后面还有内容。" else "已到结尾。"
        return buildString {
            appendLine("文件《${file.name}》$source 第 $start–$end 字，共 ${text.length} 字：$tail")
            appendLine(body)
        }
    }
}

private class ListImportedFiles(
    private val lib: Library,
    private val conversationId: String,
) : BeaconTool(
    name = "list_imported_files",
    description = "列出本对话导入过的 txt 文件及其 ID 和字数。",
) {
    override val parameters = objectSchema()

    override suspend fun permissionRequests(context: ToolContext, args: Map<String, Any?>) =
        listOf(PermissionRequest("read", "import:$conversationId"))

    override suspend fun execute(args: Map<String, Any?>): String {
        val files = lib.chat.files(conversationId)
        if (files.isEmpty()) return "本对话还没有导入文件。"
        return files.joinToString("\n") { "《${it.name}》｜ID ${it.id}｜${it.text.length} 字" }
    }
}

internal fun newId() = UUID.randomUUID().toString()
