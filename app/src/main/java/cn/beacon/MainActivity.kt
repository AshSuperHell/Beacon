package cn.beacon

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import ui.feice.mochi.basic.*
import ui.feice.mochi.effect.glass.LocalMochiBackdrop
import ui.feice.mochi.effect.glass.MochiBackdrop
import ui.feice.mochi.effect.glass.MochiGlassSurface
import ui.feice.mochi.effect.glass.mochiBackdropSource
import ui.feice.mochi.effect.glass.rememberMochiBackdrop
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.*
import ui.feice.mochi.utils.mochiEnableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        mochiEnableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val toast = rememberMochiToastState()
            val library = remember { Library(context, toast) }
            val dark = when (library.themeMode) {
                "light" -> false
                "dark" -> true
                else -> isSystemInDarkTheme()
            }
            val accent = BeaconAccent.from(library.accentColor)
            val colors = remember(dark, accent) { beaconColors(dark, accent) }
            val materials = remember(library.glassEnabled) {
                if (library.glassEnabled) mochiGlassMaterials() else MochiMaterials()
            }
            MochiTheme(colors = colors, materials = materials) {
                ProvideMochiOverscroll { Beacon(library, toast) }
            }
        }
    }
}

enum class BeaconAccent(val key: String, val label: String, val color: Color) {
    Blue("blue", "蓝色", Color(0xFF2875DE)),
    Green("green", "绿色", Color(0xFF2E9E6B)),
    Purple("purple", "紫色", Color(0xFF7A5AF8)),
    Orange("orange", "橙色", Color(0xFFE07B39)),
    Rose("rose", "玫红", Color(0xFFD94F7A));

    companion object {
        fun from(key: String) = entries.firstOrNull { it.key == key } ?: Blue
    }
}

private fun beaconColors(dark: Boolean, accent: BeaconAccent): MochiColorScheme {
    if (accent == BeaconAccent.Blue) {
        return if (dark) darkColorScheme(Color(0xFF2875DE)).copy(primary = Color(0xFF89BFFF))
        else lightColorScheme(Color(0xFF2875DE)).copy(
            primary = Color(0xFF195BD8), primaryContainer = Color(0xFFDEEBFF),
            surfaceContainer = Color(0xFFF1F4FA), onSurface = Color(0xFF12213A),
            onSurfaceVariant = Color(0xFF52627A)
        )
    }
    return if (dark) darkColorScheme(accent.color) else lightColorScheme(accent.color)
}

data class StagedFile(
    val name: String,
    val text: String,
    val workspacePath: String = "",
    val bytes: Int = text.length,
    val kind: String = stagedKind(name),
    val owned: Boolean = true,
)

private fun stagedKind(name: String): String {
    val ext = name.substringAfterLast('.', "").trim().uppercase()
    return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) ext else "TEXT"
}

data class ApprovalDecision(val approved: Boolean, val payload: Map<String, Any?>, val hint: String)

data class PendingApproval(
    val conversationId: String,
    val callId: String,
    val tool: String,
    val title: String,
    val summary: String,
    val detail: String,
    val hint: String,
    val permissions: List<PermissionRequest>,
    val payload: Map<String, Any?>,
    val editableJson: String?,
    val programId: String?,
    val originalJson: String?,
)

class Library(private val context: Context, val toast: MochiToastState) {
    val appContext: Context get() = context
    private val prefs = context.getSharedPreferences("choices", Context.MODE_PRIVATE)
    var saved by mutableStateOf(prefs.getStringSet("saved", emptySet()).orEmpty())
    var programs by mutableStateOf(emptyList<Program>())
    var schools by mutableStateOf(emptyList<School>())
    var followed by mutableStateOf(prefs.getStringSet("schools", emptySet()).orEmpty())
    fun follow(name: String) {
        followed = if (name in followed) followed - name else followed + name
        prefs.edit().putStringSet("schools", followed).apply()
    }
    private val targets = mutableStateMapOf<Int, String>()
    fun goal(max: Int) = targets[max] ?: prefs.getString("goal:$max", "").orEmpty()
    fun setGoal(max: Int, score: String) {
        targets[max] = score
        prefs.edit().putString("goal:$max", score).apply()
    }
    var loading by mutableStateOf(true)
    var importing by mutableStateOf(false)
    var error by mutableStateOf(false)
    val db = Catalog.open(context)
    val busy get() = loading || importing
    fun toggleFavorite(p: Program) {
        val on = p.id !in saved
        setSaved(p.id, on)
        toast.show(if (on) "已加入收藏" else "已取消收藏")
    }
    fun setSaved(id: String, on: Boolean) {
        saved = if (on) saved + id else saved - id
        prefs.edit().putStringSet("saved", saved).apply()
    }
    fun note(id: String) = prefs.getString("note:$id", "").orEmpty()
    fun writeNote(id: String, value: String) = prefs.edit().putString("note:$id", value).apply()

    var schoolProfiles by mutableStateOf(emptyMap<String, SchoolProfileRow>())

    var themeMode by mutableStateOf(prefs.getString("theme.mode", "system") ?: "system")
    var accentColor by mutableStateOf(prefs.getString("theme.accent", "blue") ?: "blue")
    var glassEnabled by mutableStateOf(prefs.getBoolean("theme.glass", true))
    fun applyThemeMode(mode: String) {
        themeMode = mode
        prefs.edit().putString("theme.mode", mode).apply()
    }
    fun applyAccent(key: String) {
        accentColor = key
        prefs.edit().putString("theme.accent", key).apply()
    }
    fun applyGlass(enabled: Boolean) {
        glassEnabled = enabled
        prefs.edit().putBoolean("theme.glass", enabled).apply()
    }

    var searchProvider by mutableStateOf(prefs.getString("search.provider", WebSearch.SO360) ?: WebSearch.SO360)
    var searchApiKey by mutableStateOf(prefs.getString("search.apiKey", "").orEmpty())
    fun saveSearch(provider: String, apiKey: String) {
        val valid = if (WebSearch.isValidProvider(provider)) provider else WebSearch.SO360
        searchProvider = valid
        searchApiKey = apiKey.trim()
        prefs.edit().putString("search.provider", valid).putString("search.apiKey", searchApiKey).apply()
    }

    val localApiPort = 17890
    var localApiEnabled by mutableStateOf(prefs.getBoolean("api.enabled", BuildConfig.DEBUG))
    var localApiToken by mutableStateOf(
        prefs.getString("api.token", "").orEmpty().ifBlank {
            val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
            val bytes = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            String(bytes.map { chars[(it.toInt() and 0xFF) % chars.length] }.toCharArray()).also {
                prefs.edit().putString("api.token", it).apply()
            }
        }
    )
    var localApiStatus by mutableStateOf("未启用")
    private var localApiServer: LocalApiServer? = null

    fun applyLocalApi(enabled: Boolean) {
        localApiEnabled = enabled
        prefs.edit().putBoolean("api.enabled", enabled).apply()
        syncLocalApi()
    }

    fun syncLocalApi() {
        if (localApiEnabled) {
            localApiStatus = "启动中…"
            val server = localApiServer ?: LocalApiServer(this).also { localApiServer = it }
            server.start(localApiPort)
        } else {
            localApiServer?.stop()
            localApiServer = null
            localApiStatus = "未启用"
        }
    }

    fun resetLocalApiToken() {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val bytes = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val next = String(bytes.map { chars[(it.toInt() and 0xFF) % chars.length] }.toCharArray())
        prefs.edit().putString("api.token", next).apply()
        localApiToken = next
    }

    var beaconPrompt by mutableStateOf<String?>(null)
    val workspace = Workspace(context)
    var workspaceFiles by mutableStateOf(emptyList<WorkspaceFile>())
    fun refreshWorkspace() {
        workspaceFiles = workspace.list()
    }
    suspend fun migrateWorkspaceLayout() = withContext(Dispatchers.IO) {
        if (workspace.migrateLegacyRoot()) chat.prefixLegacyWorkspacePaths()
        refreshWorkspace()
    }
    suspend fun readWorkspaceExtracted(path: String): String? = withContext(Dispatchers.IO) {
        val file = workspace.fileFor(path) ?: return@withContext null
        SourceReader.extractText(context, file)
    }
    suspend fun addWorkspaceFile(uri: Uri): Boolean {
        val path = workspace.importUri(uri) ?: return false
        withContext(Dispatchers.Main) { refreshWorkspace() }
        return path.isNotBlank()
    }
    fun deleteWorkspaceFile(path: String): Boolean {
        val deleted = workspace.delete(path)
        refreshWorkspace()
        return deleted
    }
    fun openWebLink(url: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        runCatching {
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure { toast.show("没有可打开链接的应用") }
    }
    fun askBeacon(prompt: String) {
        beaconPrompt = prompt
    }

    private val fetchedPages = object : LinkedHashMap<String, FetchedPage>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FetchedPage>?) = size > 12
    }
    fun cacheFetched(page: FetchedPage) {
        synchronized(fetchedPages) { fetchedPages[page.url] = page }
    }

    private var approvalGate: CompletableDeferred<ApprovalDecision>? = null
    var pendingApproval by mutableStateOf<PendingApproval?>(null)

    suspend fun requestApproval(request: PendingApproval): ApprovalDecision {
        val gate = CompletableDeferred<ApprovalDecision>()
        withContext(Dispatchers.Main) {
            approvalGate = gate
            pendingApproval = request
        }
        try {
            return gate.await()
        } finally {
            withContext(NonCancellable + Dispatchers.Main) {
                if (approvalGate === gate) {
                    approvalGate = null
                    pendingApproval = null
                }
            }
        }
    }

    fun respondApproval(approved: Boolean, editedJson: String? = null) {
        val gate = approvalGate ?: return
        val request = pendingApproval ?: return
        val payload = if (editedJson != null && request.editableJson != null) {
            request.payload + ("editableJson" to editedJson)
        } else request.payload
        pendingApproval = null
        approvalGate = null
        gate.complete(ApprovalDecision(approved, payload, request.hint))
    }

    fun cancelApproval() {
        val gate = approvalGate
        approvalGate = null
        pendingApproval = null
        gate?.cancel(CancellationException("已取消"))
    }

    //Beacon 对话
    val chat get() = db.chat()
    var activeConversation by mutableStateOf(prefs.getString("chat.active", "").orEmpty())
    var agentRunning by mutableStateOf(false)
    var agentPhase by mutableStateOf<String?>(null)
    var stagedFiles by mutableStateOf<List<StagedFile>>(emptyList())
    var apiKey by mutableStateOf(prefs.getString("ai.key", BuildConfig.DEEPSEEK_API_KEY).orEmpty())
    var apiBaseUrl by mutableStateOf(prefs.getString("ai.base", BuildConfig.DEEPSEEK_BASE_URL).orEmpty())
    var modelChoice by mutableStateOf(prefs.getString("ai.modelId", "").orEmpty())
    var modelOptions by mutableStateOf(AiModels.decode(prefs.getString("ai.models", "")))
    private val agents = mutableMapOf<String, BeaconAgent>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val chatScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var chatJob: Job? = null
    private var runningConversation: String? = null

    fun selectConversation(id: String) {
        activeConversation = id
        prefs.edit().putString("chat.active", id).apply()
    }

    fun saveAi(key: String, baseUrl: String, model: String) {
        apiKey = key.trim()
        apiBaseUrl = baseUrl.trim()
        modelChoice = model
        prefs.edit().putString("ai.key", apiKey).putString("ai.base", apiBaseUrl)
            .putString("ai.modelId", modelChoice).remove("ai.model").apply()
        resetAgents()
    }

    fun setModels(list: List<AiModel>) {
        modelOptions = list
        prefs.edit().putString("ai.models", AiModels.encode(list)).apply()
    }

    fun setModel(id: String) {
        if (id.isBlank() || id == modelChoice) return
        modelChoice = id
        prefs.edit().putString("ai.modelId", id).apply()
        resetAgents()
    }

    private fun resetAgents() {
        val old = agents.values.toList()
        agents.clear()
        scope.launch { old.forEach { runCatching { it.close() } } }
    }

    suspend fun fetchModels(key: String, baseUrl: String): Result<List<AiModel>> = runCatching {
        AiModels.fetch(key, baseUrl)
    }

    suspend fun resolveModelId(): String {
        modelChoice.takeIf { it.isNotBlank() }?.let { return it }
        val list = modelOptions.ifEmpty { AiModels.fetch(apiKey, apiBaseUrl) }
        val picked = AiModels.defaultChoice(list)
        withContext(Dispatchers.Main) {
            if (modelOptions.isEmpty()) setModels(list)
            setModel(picked)
        }
        return picked
    }

    suspend fun newConversation(title: String = "新对话"): Conversation {
        val now = System.currentTimeMillis()
        val conversation = Conversation(newId(), title.ifBlank { "新对话" }, now, now)
        chat.putConversation(conversation)
        withContext(Dispatchers.Main) { selectConversation(conversation.id) }
        return conversation
    }

    suspend fun deleteConversation(id: String) {
        val paths = chat.files(id).map { it.workspacePath }.filter { it.isNotBlank() }
        chat.deleteConversation(id)
        paths.forEach { runCatching { workspace.delete(it) } }
        agents.remove(id)?.let { agent -> scope.launch { runCatching { agent.close() } } }
        withContext(Dispatchers.Main) {
            if (activeConversation == id) selectConversation("")
            refreshWorkspace()
        }
    }

    //重启后从可见消息回填模型历史
    suspend fun ensureHistory(conversationId: String) {
        if (conversationId.isBlank() || chat.history(conversationId).isNotEmpty()) return
        val rows = chat.snapshot(conversationId)
            .filter { it.note != "error" && it.text.isNotBlank() }
            .mapIndexed { index, message ->
                AgentHistoryRow(conversationId, index, if (message.role == "user") "user" else "assistant", message.text)
            }
        if (rows.isNotEmpty()) chat.saveHistory(conversationId, rows)
    }

    suspend fun stageText(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                var total = 0
                val limit = 512 * 1024
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    buffer.write(chunk, 0, minOf(read, limit - total))
                    total += read
                    if (total >= limit) break
                }
                buffer.toByteArray()
            }
        }.getOrNull() ?: return@withContext false
        if (bytes.isEmpty()) return@withContext false
        if (bytes.take(8192).any { it == 0.toByte() }) return@withContext false
        val raw = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }.getOrElse { String(bytes, java.nio.charset.Charset.forName("GB18030")) }
        val text = raw.removePrefix("\uFEFF")
        if (text.isBlank()) return@withContext false
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull() ?: "导入的文本.txt"
        val path = runCatching { workspace.addBytes(name, bytes) }.getOrNull() ?: return@withContext false
        val staged = StagedFile(name, text, path, bytes.size, stagedKind(name))
        withContext(Dispatchers.Main) {
            stagedFiles = stagedFiles + staged
            refreshWorkspace()
        }
        true
    }

    fun removeStaged(file: StagedFile) {
        stagedFiles = stagedFiles.filterNot { it.workspacePath == file.workspacePath && it.name == file.name && it.owned == file.owned }
        if (file.owned && file.workspacePath.isNotBlank()) deleteWorkspaceFile(file.workspacePath)
    }

    fun discardStaged() {
        if (stagedFiles.isEmpty()) return
        val paths = stagedFiles.filter { it.owned }.map { it.workspacePath }.filter { it.isNotBlank() }
        stagedFiles = emptyList()
        paths.forEach { runCatching { workspace.delete(it) } }
        refreshWorkspace()
    }

    suspend fun stageWorkspace(path: String): Boolean = withContext(Dispatchers.IO) {
        val normalized = runCatching { workspace.normalizePath(path) }.getOrNull() ?: return@withContext false
        val size = workspace.size(normalized)
        if (size <= 0 || size > 512 * 1024) return@withContext false
        val text = workspace.readText(normalized) ?: return@withContext false
        if (text.isBlank()) return@withContext false
        val staged = StagedFile(
            name = normalized.substringAfterLast('/'),
            text = text,
            workspacePath = normalized,
            bytes = size.toInt(),
            kind = stagedKind(normalized),
            owned = false,
        )
        withContext(Dispatchers.Main) { stagedFiles = stagedFiles + staged }
        true
    }

    suspend fun sendChat(conversationId: String, prompt: String, files: List<StagedFile>) {
        val dao = chat
        val now = System.currentTimeMillis()
        val conversation = conversationId
        ensureHistory(conversation)
        val stored = files.mapIndexed { index, staged ->
            //引用的应用空间文件不归对话所有，删除对话时不能删掉原文件
            val copy = if (staged.owned) staged.workspacePath else ""
            ImportedFile(newId(), conversation, staged.name, staged.text, now + index, copy)
                .also { dao.putFile(it) }
        }
        dao.putMessage(
            ChatMessage(
                id = newId(), conversationId = conversation, role = "user",
                text = prompt.trim(), time = now,
                fileId = stored.joinToString(",") { it.id }.ifBlank { null },
                fileName = stored.joinToString("\n") { it.name }.ifBlank { null },
            )
        )
        val existing = dao.conversation(conversation)
        if (existing != null && existing.title == "新对话") {
            val title = (prompt.ifBlank { stored.firstOrNull()?.name.orEmpty() }).trim().replace(Regex("\\s+"), " ").take(24)
            if (title.isNotBlank()) dao.rename(conversation, title, now)
        }
        withContext(Dispatchers.Main) {
            agentRunning = true
            agentPhase = "正在思考"
            runningConversation = conversation
        }
        try {
            val input = buildString {
                append(prompt.trim().ifBlank { if (stored.isNotEmpty()) "帮我整理这些文件。" else "你好" })
                if (stored.isNotEmpty()) {
                    append("\n\n[用户导入了 ${stored.size} 个文件：")
                    stored.forEachIndexed { index, file ->
                        append("\n${index + 1}. 《${file.name}》，共 ${file.text.length} 字，文件 ID：${file.id}")
                    }
                    append("\n请按需调用 read_imported_file 读取内容后再回答。]")
                }
            }
            val agent = agents[conversation] ?: BeaconAgent(this, conversation, resolveModelId()).also { agents[conversation] = it }
            val answer = agent.run(input).trim().ifBlank { "这次没有返回内容，请换个问法。" }
            if (dao.conversation(conversation) != null) {
                dao.putMessage(ChatMessage(newId(), conversation, "assistant", answer, System.currentTimeMillis()))
                //ADK 会话在内存；问答后写库，重启时回放
                dao.appendHistory(conversation, input, answer)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (dao.conversation(conversation) != null) {
                dao.putMessage(
                    ChatMessage(
                        newId(), conversation, "assistant", friendlyError(e),
                        System.currentTimeMillis(), note = "error",
                    )
                )
            }
        } finally {
            dao.touch(conversation, System.currentTimeMillis())
            withContext(Dispatchers.Main) {
                agentRunning = false
                agentPhase = null
                if (runningConversation == conversation) runningConversation = null
            }
        }
    }

    //跑在应用级作用域，切标签或离页不中断
    fun sendChatAsync(
        conversationId: String?,
        prompt: String,
        files: List<StagedFile>,
        onConversation: (String) -> Unit,
    ) {
        if (agentRunning) return
        agentRunning = true
        chatJob = chatScope.launch {
            try {
                val id = conversationId?.takeIf { it.isNotBlank() } ?: newConversation(
                    (prompt.ifBlank { files.firstOrNull()?.name.orEmpty() }).trim()
                        .replace(Regex("\\s+"), " ").take(24)
                ).id
                onConversation(id)
                sendChat(id, prompt, files)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast.show(friendlyError(e))
            } finally {
                agentRunning = false
                agentPhase = null
            }
        }
    }

    fun cancelChat() {
        cancelApproval()
        chatJob?.cancel()
        chatJob = null
        //中止后丢弃当前会话的 ADK 实例，下一轮从历史重建，避免残留半截工具调用
        val running = runningConversation
        runningConversation = null
        if (running != null) {
            agents.remove(running)?.let { agent -> scope.launch { runCatching { agent.close() } } }
        }
    }
}

private fun friendlyError(e: Throwable): String {
    val text = generateSequence(e) { it.cause }.mapNotNull { it.message }.joinToString(" ").take(600)
    val lower = text.lowercase()
    return when {
        "401" in text || "authentication" in lower || "invalid api key" in lower || "invalid_api_key" in lower ->
            "DeepSeek 拒绝了当前密钥（401）。到「设置」里换成有效的 API 密钥后再试。"
        "402" in text || "insufficient balance" in lower || "余额" in text ->
            "DeepSeek 账户余额不足（402），充值或换一个密钥后再试。"
        "429" in text || "rate limit" in lower -> "请求太频繁（429），稍等一会儿再试。"
        "415" in text -> "接口拒绝了请求格式（415），请更新应用后重试。"
        "llm calls limit" in lower || "number of steps" in lower || "maxagentiterations" in lower ->
            "这一轮查询步骤太多，已经中断。把问题拆小一点，或再发一次让我继续。"
        "还没有配置" in text -> text
        "failed resolution" in lower || "noclassdeffound" in lower -> "智能体组件没有加载完整，请重新安装应用后再试。"
        "stream ended" in lower || "stream error" in lower -> "模型响应中断了，请再发一次。"
        "timeout" in lower || "timed out" in lower -> "连接 DeepSeek 超时，请检查网络后重试。"
        text.isBlank() -> "这次没有跑通，请稍后重试。"
        else -> "这次没有跑通：" + text.take(240)
    }
}

@Composable
private fun Beacon(library: Library, toast: MochiToastState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val nav = rememberMochiNavigator("home")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !library.busy) scope.launch {
            library.importing = true
            try {
                val count = library.db.import(context, uri)
                toast.show("已更新 $count 个项目")
            } catch (e: Exception) {
                toast.show("导入失败，请检查 Beacon 数据包")
            } finally {
                library.importing = false
            }
        }
    }
    LaunchedEffect(library) {
        library.migrateWorkspaceLayout()
        library.syncLocalApi()
    }
    LaunchedEffect(Unit) {
        try {
            withContext(Dispatchers.IO) {
                val prefs = context.getSharedPreferences("choices", Context.MODE_PRIVATE)
                val staleKeys = prefs.all.keys.filter { it.startsWith("school.logo.") }
                if (staleKeys.isNotEmpty()) prefs.edit().also { ed -> staleKeys.forEach { ed.remove(it) }; ed.apply() }
                library.db.schoolProfiles().seed(readDirectoryProfiles(context))
            }
            val missingSeeded = mutableSetOf<String>()
            combine(
                library.db.entries().observe().map { rows -> library.db.decode(rows) }.flowOn(Dispatchers.Default),
                library.db.schoolProfiles().observe(),
            ) { programs, profiles -> Pair(programs, profiles.associateBy { it.school }) }
                .collect { (programs, profileMap) ->
                    val merged = profileMap.toMutableMap()
                    val toSeed = mutableListOf<SchoolProfileRow>()
                    programs.forEach { p ->
                        if (p.school !in merged && missingSeeded.add(p.school)) {
                            defaultSchoolProfile(p.school, p.area).also { merged[p.school] = it; toSeed += it }
                        }
                    }
                    if (toSeed.isNotEmpty()) withContext(Dispatchers.IO) { library.db.schoolProfiles().seed(toSeed) }
                    library.programs = programs
                    library.schoolProfiles = merged
                    //院校列表只列数据库实际有项目的学校，校情字段全部来自 SchoolProfile 表
                    library.schools = programs.distinctBy { it.school }.map { p ->
                        (merged[p.school] ?: defaultSchoolProfile(p.school, p.area)).toSchool()
                    }.sortedBy { it.name }
                    library.loading = false
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("Beacon", "Catalog", e)
            library.error = true
            library.loading = false
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 780.dp
        val show: (Program) -> Unit = { nav.push(it.id) }
        val openBeacon: (String?) -> Unit = { prompt ->
            if (prompt != null) library.askBeacon(prompt)
            nav.push("beacon")
        }
        MochiNavHost(nav, Modifier.fillMaxSize()) { route ->
            when {
                route == "home" -> Home(
                    library, wide, show,
                    openSchool = { nav.push("school:" + it.name) },
                    openFavorites = { nav.push("favorites") },
                    openDocuments = { nav.push("documents") },
                    openManage = { nav.push("manage") },
                    openOverview = { nav.push("overview") },
                    openBeacon = { openBeacon(null) },
                )
                route == "overview" -> DataOverview(library)
                route == "manage" -> DataManagement(library, pick = {
                    picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                }, openBeacon = { openBeacon(null) })
                route == "favorites" -> Browse(library, wide, true, show, back = true, browse = { nav.pop() })
                route == "documents" -> Documents(
                    library,
                    wide,
                    back = true,
                    manage = { nav.push("manage") },
                    openProgram = { id -> nav.push(id) },
                    openSchool = { name -> nav.push("school:$name") },
                )
                route == "beacon" -> BeaconChat(library, onBack = { nav.pop() })
                route.startsWith("school:") -> {
                    library.schools.find { it.name == route.removePrefix("school:") }?.let {
                        SchoolProfile(library, it, true, show)
                    }
                }
                else -> library.programs.find { it.id == route }?.let { Detail(library, it, back = true) }
            }
        }
        MochiToastHost(toast)
    }
}

@Composable
private fun Home(
    library: Library,
    wide: Boolean,
    show: (Program) -> Unit,
    openSchool: (School) -> Unit,
    openFavorites: () -> Unit,
    openDocuments: () -> Unit,
    openManage: () -> Unit,
    openOverview: () -> Unit,
    openBeacon: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val holder = rememberSaveableStateHolder()
    var workspaceOpen by rememberSaveable { mutableStateOf(false) }
    val backdrop = rememberMochiBackdrop(MochiDefaults.groupedBackground())
    val items = remember {
        persistentListOf(
            MochiTabItem("院校", selectedIcon = { tint -> MochiIonicon("school", tint = tint) }) {
                MochiIonicon("school-outline", tint = it)
            },
            MochiTabItem("专业", selectedIcon = { tint -> MochiIonicon("search", tint = tint) }) {
                MochiIonicon("search-outline", tint = it)
            },
            MochiTabItem("我的", selectedIcon = { tint -> MochiIonicon("person-circle", tint = tint) }) {
                MochiIonicon("person-circle-outline", tint = it)
            },
            MochiTabItem("设置", selectedIcon = { tint -> MochiIonicon("settings", tint = tint) }) {
                MochiIonicon("settings-outline", tint = it)
            }
        )
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomInset = navBottom + 88.dp
    Box(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground())) {
        CompositionLocalProvider(LocalMochiBottomBarInset provides bottomInset) {
            Box(Modifier.fillMaxSize().mochiBackdropSource(backdrop)) {
                holder.SaveableStateProvider(tab) {
                    when (tab) {
                        0 -> Schools(library, wide, openSchool, show)
                        1 -> Browse(library, wide, false, show) { tab = 1 }
                        2 -> Mine(library, openFavorites, openDocuments, openManage, openBeacon, openOverview) { workspaceOpen = true }
                        else -> SettingsPage(library)
                    }
                }
            }
        }
        CompositionLocalProvider(LocalMochiBackdrop provides backdrop) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().mochiHideWhenCovered()
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MochiTabBar(
                    selectedIndex = tab,
                    onSelect = { tab = it },
                    items = items,
                    modifier = Modifier.weight(1f),
                    windowInsets = WindowInsets(0),
                    backdrop = backdrop,
                )
                BeaconTabButton(backdrop, openBeacon)
            }
        }
        WorkspaceOverlay(library, workspaceOpen) { workspaceOpen = false }
    }
}

@Composable
private fun BeaconTabButton(backdrop: MochiBackdrop, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val colors = MochiTheme.colorScheme
    MochiGlassSurface(
        modifier = Modifier.size(64.dp).clickable(
            interactionSource = source,
            indication = null,
            role = Role.Button,
            onClick = onClick,
        ),
        material = MochiTheme.materials.bar,
        backdrop = backdrop,
        cornerRadius = 32.dp,
        interactionSource = source,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            MochiIonicon("sparkles", tint = colors.primary, size = 21.dp)
            Text("Beacon", style = MochiTheme.textStyles.footnote, color = colors.primary)
        }
    }
}
