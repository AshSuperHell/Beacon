package cn.beacon

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.Executors

private const val TAG = "BeaconLocalApi"
private const val MAX_BODY = 16 * 1024 * 1024

class ApiException(val code: Int, message: String, val extra: JSONObject? = null) :
    Exception(message)

//只绑定回环地址供 adb forward 访问，除健康检查外全部要求 Bearer 令牌
internal class LocalApiServer(private val lib: Library) {
    private var server: ServerSocket? = null
    @Volatile private var running = false
    private val pool = Executors.newCachedThreadPool()

    fun start(port: Int = lib.localApiPort) {
        if (running) return
        running = true
        pool.execute {
            try {
                val socket = ServerSocket()
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
                server = socket
                runBlocking { withContext(Dispatchers.Main) { lib.localApiStatus = "运行中 · 127.0.0.1:$port" } }
                while (running) {
                    val client = try {
                        socket.accept()
                    } catch (e: Exception) {
                        if (running) Log.e(TAG, "accept", e)
                        break
                    }
                    pool.execute { runCatching { serve(client) } }
                }
            } catch (e: Exception) {
                if (running) {
                    running = false
                    runBlocking { withContext(Dispatchers.Main) { lib.localApiStatus = "启动失败：${e.message ?: "端口被占用"}" } }
                    Log.e(TAG, "start", e)
                }
            }
        }
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
        lib.localApiStatus = "未启用"
    }

    private fun serve(socket: Socket) {
        runBlocking(Dispatchers.IO) { handleConnection(socket) }
    }

    private suspend fun handleConnection(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 180_000
            val input = s.getInputStream()
            val requestLine = readLine(input)
            if (requestLine.isBlank()) return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return write(s, 400, jsonError("请求格式错误"))
            val method = parts[0].uppercase()
            val target = parts[1]
            val headers = linkedMapOf<String, String>()
            while (true) {
                val line = readLine(input)
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
            val rawPath = target.substringBefore('?')
            val query = parseQuery(target.substringAfter('?', ""))
            val bodyBytes = try {
                readBody(input, headers)
            } catch (e: ApiException) {
                return write(s, e.code, jsonError(e.message ?: "请求体过大"))
            }

            val expected = lib.localApiToken
            val auth = headers["authorization"].orEmpty().removePrefix("Bearer ").trim()
            val provided = headers["x-beacon-token"].orEmpty().ifBlank { auth }
            val authorized = provided.isNotBlank() && MessageDigest.isEqual(
                provided.toByteArray(StandardCharsets.UTF_8), expected.toByteArray(StandardCharsets.UTF_8)
            )
            if (method == "OPTIONS") {
                write(s, 204, "", contentType = "text/plain; charset=utf-8")
                return
            }
            if (method == "GET" && rawPath == "/api/health") {
                write(s, 200, JSONObject().put("ok", true).put("service", "beacon"))
                return
            }
            if (!authorized) {
                write(s, 401, jsonError("缺少或错误的访问令牌"))
                return
            }

            try {
                when {
                    method == "GET" && rawPath == "/mcp" ->
                        write(s, 405, jsonError("本服务使用无状态 POST /mcp JSON-RPC 接口"))
                    method == "POST" && rawPath == "/mcp" -> {
                        val parsed = parseBodyJson(bodyBytes)
                        if (parsed is JSONArray) {
                            val out = JSONArray()
                            for (i in 0 until parsed.length()) {
                                val item = parsed.optJSONObject(i) ?: continue
                                handleMcp(item)?.let { out.put(it) }
                            }
                            if (out.length() == 0) write(s, 202, "", contentType = "text/plain")
                            else write(s, 200, out)
                        } else {
                            val obj = parsed as JSONObject
                            val response = handleMcp(obj)
                            if (response == null) write(s, 202, "", contentType = "text/plain")
                            else write(s, 200, response)
                        }
                    }
                    else -> {
                        val route = restRoute(method, rawPath)
                        if (route == null) {
                            write(s, 404, jsonError("未知接口：$method $rawPath"))
                            return
                        }
                        val params = HashMap<String, Any?>(query)
                        if (bodyBytes.isNotEmpty() && method != "GET") {
                            when (val b = parseBodyJson(bodyBytes)) {
                                is JSONObject -> for (key in b.keys()) params[key] = unwrap(b.get(key))
                                is JSONArray -> params["items"] = b
                            }
                        }
                        if (route == "chat_approval_get") {
                            write(s, 200, JSONObject().put("pending", pendingJson() ?: JSONObject.NULL))
                            return
                        }
                        val result = dispatch(route, params)
                        write(s, 200, result)
                    }
                }
            } catch (e: ApiException) {
                val payload = e.extra ?: jsonError(e.message ?: "请求失败")
                write(s, e.code, payload)
            } catch (e: Exception) {
                write(s, 500, jsonError(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun restRoute(method: String, path: String): String? = when {
        method == "GET" && path == "/api/status" -> "beacon_status"
        method == "GET" && path == "/api/schools" -> "schools"
        method == "GET" && path == "/api/programs" -> "search_programs"
        method == "GET" && path == "/api/program" -> "get_program"
        method == "POST" && path == "/api/catalog/validate" -> "validate_programs"
        method == "POST" && path == "/api/catalog/import" -> "import_programs"
        method == "POST" && path == "/api/catalog/patch" -> "patch_program"
        method == "DELETE" && path == "/api/program" -> "delete_program"
        method == "POST" && path == "/api/school/profile" -> "save_school_profile"
        method == "DELETE" && path == "/api/school/profile" -> "delete_school_profile"
        method == "POST" && path == "/api/web/search" -> "search_web"
        method == "POST" && path == "/api/sources/download" -> "download_source_file"
        method == "GET" && path == "/api/workspace" -> "list_workspace_files"
        method == "GET" && path == "/api/workspace/file" -> "read_workspace_file"
        method == "POST" && path == "/api/workspace/file" -> "write_workspace_file"
        method == "DELETE" && path == "/api/workspace/file" -> "delete_workspace_file"
        method == "GET" && path == "/api/chat/conversations" -> "chat_conversations"
        method == "GET" && path == "/api/chat/messages" -> "chat_messages"
        method == "GET" && path == "/api/chat/pending" -> "chat_approval_get"
        method == "POST" && path == "/api/chat/send" -> "chat_send"
        method == "POST" && path == "/api/chat/cancel" -> "chat_cancel"
        method == "POST" && path == "/api/chat/approval" -> "chat_approval"
        else -> null
    }

    private suspend fun handleMcp(req: JSONObject): JSONObject? {
        val method = req.optString("method")
        val id = req.opt("id") ?: return null
        if (method.startsWith("notifications/")) return null
        fun result(value: Any?) = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", value)
        fun failure(code: Int, message: String) = JSONObject().put("jsonrpc", "2.0").put("id", id)
            .put("error", JSONObject().put("code", code).put("message", message))
        return when (method) {
            "initialize" -> {
                val pv = req.optJSONObject("params")?.optString("protocolVersion").orEmpty().ifBlank { "2025-03-26" }
                result(
                    JSONObject().put("protocolVersion", pv)
                        .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                        .put("serverInfo", JSONObject().put("name", "beacon-android").put("version", BuildConfig.VERSION_NAME))
                )
            }
            "ping" -> result(JSONObject())
            "tools/list" -> result(JSONObject().put("tools", mcpToolsSchema()))
            "tools/call" -> {
                val params = req.optJSONObject("params") ?: JSONObject()
                val name = params.optString("name")
                val args = params.optJSONObject("arguments") ?: JSONObject()
                val argMap = HashMap<String, Any?>()
                for (key in args.keys()) argMap[key] = unwrap(args.get(key))
                try {
                    val value = dispatch(name, argMap)
                    val text = when (value) {
                        is JSONObject -> value.toString(2)
                        is JSONArray -> value.toString(2)
                        else -> value.toString()
                    }
                    val content = JSONObject()
                        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
                        .put("isError", false)
                    if (value is JSONObject) content.put("structuredContent", value)
                    result(content)
                } catch (e: ApiException) {
                    val msg = if (e.extra != null) e.extra.toString(2) else e.message.orEmpty()
                    result(JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", msg))).put("isError", true))
                } catch (e: Exception) {
                    result(JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", e.message ?: "执行失败"))).put("isError", true))
                }
            }
            else -> failure(-32601, "不支持的方法：$method")
        }
    }

    private suspend fun dispatch(tool: String, p: Map<String, Any?>): Any? = withContext(Dispatchers.IO) {
        val db = lib.db
        when (tool) {
            "beacon_status" -> {
                val entries = db.entries().observe().first()
                val pending = pendingJson()
                val runningState = withContext(Dispatchers.Main) { lib.agentRunning to lib.agentPhase }
                JSONObject()
                    .put("appVersion", BuildConfig.VERSION_NAME)
                    .put("schemaVersion", 11)
                    .put("programs", entries.size)
                    .put("schools", entries.mapNotNull { runCatching { JSONObject(it.json).getString("school") }.getOrNull() }.distinct().size)
                    .put("agentRunning", runningState.first)
                    .put("agentPhase", runningState.second ?: JSONObject.NULL)
                    .put("pendingApproval", pending ?: JSONObject.NULL)
                    .put("mcpEndpoint", "http://127.0.0.1:${lib.localApiPort}/mcp")
            }
            "schools" -> {
                val rows = db.entries().observe().first().map { JSONObject(it.json).program() }
                JSONArray(rows.groupBy { it.school }.map { (school, list) ->
                    JSONObject().put("school", school).put("area", list.first().area)
                        .put("programs", list.size).put("years", list.map { it.year }.distinct().sortedDescending())
                })
            }
            "search_programs" -> {
                val school = str(p, "school")
                val q = str(p, "query").ifBlank { str(p, "q") }
                val code = str(p, "code")
                val year = num(p, "year", 0)
                val limit = num(p, "limit", 100).coerceIn(1, 2000)
                val full = bool(p, "full", false)
                val all = db.entries().observe().first().map { JSONObject(it.json) }
                val filtered = all.filter { obj ->
                    (school.isBlank() || obj.optString("school") == school || obj.optString("school").contains(school)) &&
                        (code.isBlank() || obj.optString("code") == code || obj.optString("code").startsWith(code)) &&
                        (year <= 0 || obj.optInt("year") == year) &&
                        (q.isBlank() || q.split(Regex("\\s+")).all { w ->
                            obj.toString().contains(w, true)
                        })
                }
                val out = JSONArray()
                filtered.take(limit).forEach { obj ->
                    if (full) out.put(obj)
                    else out.put(
                        JSONObject().put("id", listOf(obj.optInt("year"), obj.optString("school"), obj.optString("dept"), obj.optString("code"), obj.optString("mode")).joinToString("|"))
                            .put("school", obj.optString("school")).put("year", obj.optInt("year"))
                            .put("dept", obj.optString("dept")).put("college", obj.optString("college"))
                            .put("code", obj.optString("code")).put("name", obj.optString("name"))
                            .put("degree", obj.optString("degree")).put("mode", obj.optString("mode"))
                            .put("plan", if (obj.isNull("plan")) JSONObject.NULL else obj.optInt("plan"))
                            .put("totalPlan", if (obj.isNull("totalPlan")) JSONObject.NULL else obj.optInt("totalPlan"))
                            .put("recommendedPlan", if (obj.isNull("recommendedPlan")) JSONObject.NULL else obj.optInt("recommendedPlan"))
                    )
                }
                JSONObject().put("total", filtered.size).put("returned", out.length()).put("items", out)
            }
            "get_program" -> {
                val id = required(p, "id")
                val entry = db.entries().get(id) ?: throw ApiException(404, "未找到项目：$id")
                JSONObject(entry.json)
            }
            "validate_programs" -> {
                val patchId = str(p, "program_id")
                if (patchId.isNotBlank()) {
                    val fields = fieldString(p["fields"])
                    try {
                        val draft = db.gateway.prepare(patchId, fields)
                        JSONObject().put("valid", true).put("id", draft.proposed.id)
                            .put("proposedJson", JSONObject(draft.proposed.json))
                            .put("existing", draft.original != null)
                    } catch (e: Exception) {
                        JSONObject().put("valid", false).put("id", patchId).put("error", errText(e))
                    }
                } else {
                    val arr = programArray(p)
                    val errors = JSONArray()
                    val existingIds = JSONArray()
                    val seen = HashSet<String>()
                    val parsedIds = ArrayList<String>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i)
                        val label = obj?.let { "${it.optString("school")} ${it.optString("code")}" } ?: "非 JSON 对象"
                        try {
                            val pObj = requireNotNull(obj) { "元素不是 JSON 对象" }.program()
                            require(pObj.mode in setOf("全日制", "非全日制")) { "mode 必须是 全日制 或 非全日制" }
                            require(pObj.code.matches(Regex("[0-9A-Z]{6}"))) { "code 必须是 6 位专业代码" }
                            require(seen.add(pObj.id)) { "批次内项目 ID 重复：${pObj.id}" }
                            parsedIds.add(pObj.id)
                            if (db.entries().get(pObj.id) != null) existingIds.put(pObj.id)
                        } catch (e: Exception) {
                            errors.put(JSONObject().put("index", i).put("item", label).put("error", errText(e)))
                        }
                    }
                    JSONObject().put("valid", errors.length() == 0).put("count", arr.length())
                        .put("errorCount", errors.length()).put("existingCount", existingIds.length())
                        .put("existingIds", existingIds).put("errors", errors)
                        .put("ids", JSONArray(parsedIds))
                }
            }
            "import_programs" -> {
                val arr = programArray(p)
                val insertOnly = bool(p, "insertOnly", false)
                val errors = JSONArray()
                val entries = ArrayList<Entry>()
                val seen = HashSet<String>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i)
                    try {
                        val po = requireNotNull(obj) { "第 ${i + 1} 项不是 JSON 对象" }.program()
                        require(po.mode in setOf("全日制", "非全日制")) { "mode 必须是 全日制 或 非全日制" }
                        require(po.code.matches(Regex("[0-9A-Z]{6}"))) { "code 必须是 6 位专业代码" }
                        require(seen.add(po.id)) { "批次内项目 ID 重复：${po.id}" }
                        entries.add(Entry(po.id, obj.toString()))
                    } catch (e: Exception) {
                        errors.put(JSONObject().put("index", i).put("error", errText(e)))
                    }
                }
                if (errors.length() > 0 || arr.length() == 0) {
                    throw ApiException(
                        400, "校验未通过",
                        JSONObject().put("error", if (arr.length() == 0) "导入数组为空，未写入" else "校验未通过，未写入任何数据")
                            .put("errorCount", errors.length()).put("errors", errors)
                    )
                }
                db.store(entries, Origin.FILE, insertOnly = insertOnly)
                JSONObject().put("imported", entries.size).put("insertOnly", insertOnly)
                    .put("schools", entries.mapNotNull { runCatching { JSONObject(it.json).getString("school") }.getOrNull() }.distinct().size)
                    .put("ids", JSONArray(entries.map { it.id }))
            }
            "patch_program" -> {
                val id = required(p, "program_id")
                val fields = fieldString(p["fields"])
                val draft = try {
                    db.gateway.prepare(id, fields)
                } catch (e: Exception) {
                    throw ApiException(400, errText(e))
                }
                if (bool(p, "commit", false)) {
                    db.gateway.commitReviewed(draft)
                    JSONObject().put("committed", true).put("id", id)
                        .put("before", if (draft.before != null) JSONObject(draft.original!!.json) else JSONObject.NULL)
                        .put("after", JSONObject(draft.proposed.json))
                } else {
                    JSONObject().put("committed", false).put("id", id)
                        .put("before", if (draft.original != null) JSONObject(draft.original!!.json) else JSONObject.NULL)
                        .put("proposed", JSONObject(draft.proposed.json))
                }
            }
            "delete_program" -> {
                val id = required(p, "id")
                if (!db.gateway.deleteProgram(id)) throw ApiException(404, "未找到项目：$id")
                JSONObject().put("deleted", true).put("id", id)
            }
            "save_school_profile" -> {
                val school = required(p, "school")
                val base = db.schoolProfiles().get(school) ?: defaultSchoolProfile(school)
                fun field(k: String, old: String) = if (p.containsKey(k)) str(p, k) else old
                val merged = SchoolProfileRow(
                    school, field("area", base.area), field("city", base.city), field("owner", base.owner),
                    field("tier", base.tier), field("subjects", base.subjects), field("identifier", base.identifier),
                    field("website", base.website), field("logo", base.logo), System.currentTimeMillis(),
                )
                val saved = try {
                    db.gateway.saveSchoolProfile(merged) { lib.workspace.fileFor(it) != null }
                } catch (e: Exception) {
                    throw ApiException(400, errText(e))
                }
                JSONObject().put("saved", true).put("row", JSONObject(db.gateway.schoolProfileJson(saved)))
            }
            "delete_school_profile" -> {
                val school = required(p, "school")
                JSONObject().put("deleted", db.gateway.deleteSchoolProfile(school)).put("school", school)
            }
            "list_workspace_files" -> {
                val list = lib.workspace.list()
                JSONArray(list.map { JSONObject().put("path", it.path).put("size", it.size).put("modified", it.modified) })
            }
            "read_workspace_file" -> {
                val path = required(p, "path")
                val ext = SourceReader.extension(path)
                val text = if (ext in setOf("pdf", "docx", "xlsx", "doc", "xls")) {
                    try {
                        lib.readWorkspaceExtracted(lib.workspace.normalizePath(path))
                    } catch (e: Exception) {
                        throw ApiException(400, errText(e))
                    }
                } else lib.workspace.readText(path)
                if (text == null) throw ApiException(404, "文件不存在或不是文本：$path")
                JSONObject().put("path", lib.workspace.normalizePath(path)).put("content", text)
            }
            "search_web" -> {
                val q = required(p, "query")
                val provider = str(p, "provider").ifBlank { lib.searchProvider }
                val hits = WebSearch.search(
                    query = q,
                    limit = num(p, "limit", 8),
                    provider = provider,
                    apiKey = str(p, "apiKey").ifBlank { lib.searchApiKey },
                    site = str(p, "site"),
                    fileType = str(p, "filetype").ifBlank { str(p, "fileType") },
                )
                JSONObject().put("provider", provider).put("count", hits.size)
                    .put("items", JSONArray(hits.map { JSONObject().put("title", it.title).put("url", it.url).put("snippet", it.snippet) }))
            }
            "download_source_file" -> {
                val res = try {
                    downloadSourceFile(
                        context = lib.appContext,
                        workspace = lib.workspace,
                        rawUrl = required(p, "url"),
                        school = required(p, "school"),
                        category = str(p, "category"),
                        fileName = str(p, "filename"),
                    )
                } catch (e: Exception) {
                    throw ApiException(400, errText(e))
                }
                withContext(Dispatchers.Main) { lib.refreshWorkspace() }
                JSONObject().put("path", res.path).put("school", res.school).put("category", res.category)
                    .put("size", res.size).put("sha256", res.sha256).put("reused", res.reused)
                    .put("extractedChars", res.extractedChars).put("extractNote", res.extractNote)
            }
            "write_workspace_file" -> {
                val path = required(p, "path")
                val content = p["content"]?.toString() ?: ""
                val saved = try {
                    lib.workspace.writeText(path, content)
                } catch (e: Exception) {
                    throw ApiException(400, errText(e))
                }
                withContext(Dispatchers.Main) { lib.refreshWorkspace() }
                JSONObject().put("written", true).put("path", saved).put("chars", content.length)
            }
            "delete_workspace_file" -> {
                val path = required(p, "path")
                val ok = withContext(Dispatchers.Main) { lib.deleteWorkspaceFile(path) }
                JSONObject().put("deleted", ok).put("path", path)
            }
            "chat_conversations" -> {
                val rows = db.chat().conversations().first()
                JSONArray(rows.map {
                    JSONObject().put("id", it.id).put("title", it.title).put("updated", it.updated)
                })
            }
            "chat_messages" -> {
                val convId = str(p, "conversationId").ifBlank { str(p, "id") }
                if (convId.isBlank()) throw ApiException(400, "缺少 conversationId")
                val rows = db.chat().snapshot(convId)
                val arr = JSONArray(rows.map { m ->
                    JSONObject().put("role", m.role).put("text", m.text).put("time", m.time)
                        .put("fileName", m.fileName ?: JSONObject.NULL).put("note", m.note)
                })
                val pending = pendingJson()
                val pendingObj = pending?.let { it as? JSONObject }
                JSONObject().put("conversationId", convId).put("messages", arr)
                    .put("pendingApproval", if (pendingObj != null) pendingObj else JSONObject.NULL)
            }
            "chat_send" -> {
                val text = required(p, "text")
                var cid = str(p, "conversationId")
                if (cid.isBlank()) cid = lib.newConversation(text.trim().replace(Regex("\\s+"), " ").take(24)).id
                withContext(Dispatchers.Main) { lib.sendChatAsync(cid, text, emptyList()) {} }
                val waitSec = num(p, "waitSeconds", 0).coerceIn(0, 180)
                if (waitSec == 0) {
                    JSONObject().put("conversationId", cid).put("started", true)
                } else {
                    val deadline = System.currentTimeMillis() + waitSec * 1000L
                    while (System.currentTimeMillis() < deadline) {
                        kotlinx.coroutines.delay(500)
                        val state = withContext(Dispatchers.Main) { Triple(lib.agentRunning, lib.agentPhase, lib.pendingApproval) }
                        if (!state.first) break
                        if (state.third != null && state.third!!.conversationId == cid) {
                            return@withContext JSONObject().put("conversationId", cid).put("running", true)
                                .put("awaitingApproval", true).put("pendingApproval", pendingJson())
                        }
                    }
                    val running = withContext(Dispatchers.Main) { lib.agentRunning }
                    val msgs = db.chat().snapshot(cid)
                    val lastAssistant = msgs.lastOrNull { it.role == "assistant" }
                    JSONObject().put("conversationId", cid).put("running", running)
                        .put("awaitingApproval", withContext(Dispatchers.Main) { lib.pendingApproval != null })
                        .put("pendingApproval", pendingJson() ?: JSONObject.NULL)
                        .put("reply", lastAssistant?.text ?: "").put("note", lastAssistant?.note ?: "")
                }
            }
            "chat_cancel" -> {
                withContext(Dispatchers.Main) { lib.cancelChat() }
                JSONObject().put("cancelled", true)
            }
            "chat_approval" -> {
                val approved = bool(p, "approved", true)
                val edited = str(p, "json").ifBlank { str(p, "editedJson") }.ifBlank { null }
                val responded = withContext(Dispatchers.Main) {
                    if (lib.pendingApproval == null) false
                    else { lib.respondApproval(approved, edited); true }
                }
                JSONObject().put("responded", responded).put("approved", approved)
            }
            else -> throw ApiException(404, "未知工具或接口：$tool")
        }
    }

    private suspend fun pendingJson(): Any? {
        val req = withContext(Dispatchers.Main) { lib.pendingApproval } ?: return null
        return JSONObject().put("conversationId", req.conversationId).put("callId", req.callId)
            .put("tool", req.tool).put("title", req.title).put("summary", req.summary)
            .put("detail", req.detail).put("hint", req.hint)
            .put("editableJson", req.editableJson ?: JSONObject.NULL)
            .put("permissions", JSONArray(req.permissions.map { JSONObject().put("action", it.action).put("resource", it.resource) }))
    }

    private fun mcpToolsSchema(): JSONArray {
        fun strProp(desc: String) = JSONObject().put("type", "string").put("description", desc)
        fun intProp(desc: String) = JSONObject().put("type", "integer").put("description", desc)
        fun boolProp(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
        fun objProp(desc: String) = JSONObject().put("type", "object").put("description", desc)
        fun tool(name: String, desc: String, props: JSONObject, required: List<String> = emptyList()) =
            JSONObject().put("name", name).put("description", desc)
                .put("inputSchema", JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(required)))

        return JSONArray().apply {
            put(tool("beacon_status", "读取 Beacon 数据库规模、运行状态与当前待审批卡片", JSONObject()))
            put(tool("schools", "列出数据库实际收录的院校及项目数", JSONObject()))
            put(tool("search_programs", "检索本地招生项目，返回精简字段或完整 JSON", JSONObject()
                .put("school", strProp("学校名称或关键字")).put("query", strProp("全文关键词，空格分隔多个词"))
                .put("code", strProp("专业代码或前缀")).put("year", intProp("招生年份"))
                .put("limit", intProp("返回上限，默认 100")).put("full", boolProp("true 返回完整 Program JSON"))))
            put(tool("get_program", "按项目 ID 读取完整 Program JSON", JSONObject().put("id", strProp("年份|学校|院系|代码|学习方式")), listOf("id")))
            put(tool("validate_programs", "校验招生项目数组（不写库），返回每项具体错误或已有记录列表；也可传 program_id+fields 校验补丁", JSONObject()
                .put("items", JSONObject().put("type", "array").put("items", JSONObject().put("type", "object")).put("description", "完整 Program JSON 对象数组"))
                .put("json", strProp("Program JSON 数组字符串，与 items 二选一"))
                .put("program_id", strProp("补丁模式：目标项目 ID")).put("fields", strProp("补丁模式：字段 JSON 对象"))))
            put(tool("import_programs", "原子校验并导入完整招生项目 JSON 数组到本地数据库，全部合法才写库并重建索引", JSONObject()
                .put("items", JSONObject().put("type", "array").put("items", JSONObject().put("type", "object")).put("description", "完整 Program JSON 对象数组"))
                .put("json", strProp("Program JSON 数组字符串，与 items 二选一"))
                .put("insertOnly", boolProp("true 只补缺不覆盖已有 ID，默认 false 覆盖更新"))))
            put(tool("patch_program", "按字段补丁更新招生项目（保留未给字段与其他年份 lines/admissions）；commit=false 预览，true 直接写库", JSONObject()
                .put("program_id", strProp("项目 ID"))
                .put("fields", objProp("要修改的字段对象，如 plan、totalPlan、recommendedPlan、tracks、lines、catalogUrl 等"))
                .put("commit", boolProp("true 立即写库，false 返回预览 JSON")), listOf("program_id", "fields")))
            put(tool("delete_program", "按项目 ID 删除一条招生项目并清理检索索引", JSONObject().put("id", strProp("项目 ID")), listOf("id")))
            put(tool("save_school_profile", "新增或覆盖院校校情 SchoolProfile 记录（共用校情校验接口）", JSONObject()
                .put("school", strProp("学校全名")).put("area", strProp("省/直辖市")).put("city", strProp("城市"))
                .put("owner", strProp("主管部门")).put("tier", strProp("985/211/双非/其他单位")).put("subjects", strProp("双一流学科"))
                .put("identifier", strProp("学校标识码")).put("website", strProp("官网 http/https")).put("logo", strProp("校徽图片链接或空间相对路径")), listOf("school")))
            put(tool("delete_school_profile", "删除指定学校的 SchoolProfile 校情记录（不删招生项目）", JSONObject().put("school", strProp("学校全名")), listOf("school")))
            put(tool("list_workspace_files", "列出应用空间文件", JSONObject()))
            put(tool("read_workspace_file", "读取应用空间文本文件", JSONObject().put("path", strProp("相对路径")), listOf("path")))
            put(tool("write_workspace_file", "写入应用空间文本文件（上限 512KB）", JSONObject().put("path", strProp("相对路径")).put("content", strProp("文本内容")), listOf("path", "content")))
            put(tool("delete_workspace_file", "删除应用空间文件", JSONObject().put("path", strProp("相对路径")), listOf("path")))
            put(tool("chat_conversations", "列出 Beacon 对话", JSONObject()))
            put(tool("chat_messages", "读取指定对话的消息列表与待审批卡片", JSONObject().put("conversationId", strProp("对话 ID")), listOf("conversationId")))
            put(tool("chat_send", "向 Beacon 智能体发送提问；waitSeconds>0 时等待回复或审批卡出现再返回", JSONObject()
                .put("text", strProp("提问内容")).put("conversationId", strProp("对话 ID，留空新建对话"))
                .put("waitSeconds", intProp("最长等待秒数，0 表示立即返回，默认 0")), listOf("text")))
            put(tool("chat_cancel", "中止正在运行的智能体任务", JSONObject()))
            put(tool("chat_approval", "批准或拒绝当前待审批卡片，可传修改后的 editable JSON", JSONObject()
                .put("approved", boolProp("true 批准，false 拒绝")).put("json", strProp("修改后的 JSON 字符串（仅可编辑审批有效）")), listOf("approved")))
            put(tool("search_web", "联网搜索关键词，返回标题/链接/摘要，无需审批；支持 site 限定域名和 filetype 限定后缀", JSONObject()
                .put("query", strProp("搜索关键词")).put("limit", intProp("返回条数，默认 8"))
                .put("site", strProp("可选限定域名")).put("filetype", strProp("可选限定后缀，如 pdf"))
                .put("provider", strProp("可选覆盖搜索源：so360 / bing / tavily / jina")), listOf("query")))
            put(tool("download_source_file", "下载 http/https 直链的 PDF/Word/Excel 源文件并按 <学校名>/<分类>/ 归档到资料库，校验魔数与 50MB 上限，无需审批", JSONObject()
                .put("url", strProp("源文件直链")).put("school", strProp("学校全名"))
                .put("category", strProp("招生目录/招生计划/复试分数线/录取名单/报考统计/招生章程/其他资料"))
                .put("filename", strProp("可选自定义文件名")), listOf("url", "school")))
        }
    }

    private fun programArray(p: Map<String, Any?>): JSONArray {
        val raw = p["items"]
        if (raw is JSONArray) return raw
        if (raw is List<*>) return JSONArray(raw.map { unwrap(it) })
        val strJson = p["json"]?.toString()
            ?: (p["body"] as? String)
        if (!strJson.isNullOrBlank()) {
            return try {
                val trimmed = strJson.trim()
                when {
                    trimmed.startsWith("[") -> JSONArray(trimmed)
                    trimmed.startsWith("{") -> {
                        val obj = JSONObject(trimmed)
                        when {
                            obj.has("items") -> obj.getJSONArray("items")
                            obj.has("programs") -> obj.getJSONArray("programs")
                            obj.has("json") -> JSONArray(obj.getString("json"))
                            else -> throw IllegalArgumentException("JSON 对象中缺少 items/programs/json 字段")
                        }
                    }
                    else -> throw IllegalArgumentException("JSON 既不是数组也不是对象")
                }
            } catch (e: Exception) {
                throw ApiException(400, "JSON 解析失败：${e.message}")
            }
        }
        throw ApiException(400, "请提供 items 数组或 json 字符串")
    }

    private fun fieldString(raw: Any?): String = when (raw) {
        is JSONObject -> raw.toString()
        is Map<*, *> -> JSONObject(raw.mapKeys { it.key.toString() }).toString()
        is String -> raw
        else -> throw ApiException(400, "缺少 fields 字段对象")
    }

    private fun required(p: Map<String, Any?>, key: String): String =
        p[key]?.toString()?.takeIf { it.isNotBlank() } ?: throw ApiException(400, "缺少必填参数：$key")

    private fun str(p: Map<String, Any?>, key: String): String {
        val v = p[key] ?: return ""
        val s = v.toString()
        return if (s == "null") "" else s
    }

    private fun num(p: Map<String, Any?>, key: String, default: Int): Int {
        val v = p[key] ?: return default
        return when (v) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull() ?: default
            else -> default
        }
    }

    private fun bool(p: Map<String, Any?>, key: String, default: Boolean): Boolean {
        val v = p[key] ?: return default
        return when (v) {
            is Boolean -> v
            is String -> v.equals("true", true) || v == "1"
            is Number -> v.toInt() != 0
            else -> default
        }
    }

    private fun errText(e: Throwable): String =
        generateSequence(e) { it.cause }.mapNotNull { it.message }.firstOrNull { it != "Failed requirement." }
            ?: e.message ?: e.javaClass.simpleName

    private fun jsonError(msg: String) = JSONObject().put("ok", false).put("error", msg)

    private fun unwrap(value: Any?): Any? = when (value) {
        is JSONObject -> { if (value == JSONObject.NULL) null else value }
        is JSONArray -> value
        JSONObject.NULL -> null
        else -> value
    }

    private fun readLine(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) break
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
            if (buf.size() > 32 * 1024) throw ApiException(400, "请求头过长")
        }
        return buf.toString(StandardCharsets.UTF_8.name())
    }

    private fun readBody(input: InputStream, headers: Map<String, String>): ByteArray {
        val te = headers["transfer-encoding"].orEmpty().lowercase()
        val out = ByteArrayOutputStream()
        if ("chunked" in te) {
            while (true) {
                val line = readLine(input)
                val size = line.substringBefore(';').trim().toIntOrNull(16) ?: throw ApiException(400, "chunk 长度错误")
                if (size == 0) {
                    while (readLine(input).isNotEmpty()) Unit
                    break
                }
                val chunk = ByteArray(size)
                var read = 0
                while (read < size) {
                    val n = input.read(chunk, read, size - read)
                    if (n < 0) throw ApiException(400, "请求体不完整")
                    read += n
                }
                out.write(chunk)
                readLine(input)
                if (out.size() > MAX_BODY) throw ApiException(413, "请求体超过 16MB 上限")
            }
        } else {
            val len = headers["content-length"]?.toLongOrNull() ?: 0L
            if (len > MAX_BODY) throw ApiException(413, "请求体超过 16MB 上限")
            if (len > 0) {
                val buf = ByteArray(16 * 1024)
                var remaining = len
                while (remaining > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n < 0) break
                    out.write(buf, 0, n)
                    remaining -= n
                }
            }
        }
        return out.toByteArray()
    }

    private fun parseBodyJson(bytes: ByteArray): Any {
        val text = String(bytes, StandardCharsets.UTF_8).trim()
        if (text.isEmpty()) return JSONObject()
        return try {
            when {
                text.startsWith("[") -> JSONArray(text)
                text.startsWith("{") -> JSONObject(text)
                else -> JSONObject().put("text", text)
            }
        } catch (e: Exception) {
            throw ApiException(400, "请求 JSON 解析失败：${e.message}")
        }
    }

    private fun parseQuery(qs: String): Map<String, String> {
        if (qs.isBlank()) return emptyMap()
        return qs.split('&').mapNotNull { part ->
            val i = part.indexOf('=')
            if (i <= 0) null
            else URLDecoder.decode(part.substring(0, i), "UTF-8") to URLDecoder.decode(part.substring(i + 1), "UTF-8")
        }.toMap()
    }

    private fun write(socket: Socket, status: Int, body: Any?, contentType: String = "application/json; charset=utf-8") {
        val bytes = when (body) {
            null -> "null"
            is JSONObject -> body.toString()
            is JSONArray -> body.toString()
            else -> body.toString()
        }.toByteArray(StandardCharsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"; 202 -> "Accepted"; 204 -> "No Content"; 400 -> "Bad Request"
            401 -> "Unauthorized"; 404 -> "Not Found"; 405 -> "Method Not Allowed"
            413 -> "Payload Too Large"; 500 -> "Internal Server Error"; else -> "Status"
        }
        val head = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.UTF_8)
        val out = socket.getOutputStream()
        out.write(head)
        out.write(bytes)
        out.flush()
    }
}
