package cn.beacon

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.*
import ui.feice.mochi.effect.glass.MochiBackdrop
import ui.feice.mochi.effect.glass.MochiGlassSurface
import ui.feice.mochi.effect.glass.mochiBackdropSource
import ui.feice.mochi.effect.glass.rememberMochiBackdrop
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val suggestions = listOf(
    "085400 有哪些学校",
    "对比上交和杭电的电子信息",
    "整理我收藏的项目",
    "帮我联网查目标院校的公告",
)

private fun clockTime(time: Long) = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(time))

private fun relativeTime(time: Long): String {
    val diff = System.currentTimeMillis() - time
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
        else -> SimpleDateFormat("MM-dd", Locale.CHINA).format(Date(time))
    }
}

private fun prettyJson(raw: String): String =
    runCatching { org.json.JSONObject(raw).toString(2).replace("\\/", "/") }.getOrDefault(raw)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BeaconChat(lib: Library, onBack: () -> Unit) {
    val chat = lib.chat
    val scope = rememberCoroutineScope()
    val conversationsFlow = remember(lib) { chat.conversations() }
    val conversations by conversationsFlow.collectAsState(emptyList())
    var active by rememberSaveable { mutableStateOf(lib.activeConversation) }
    val messagesFlow = remember(active) { chat.messages(active) }
    val messages by messagesFlow.collectAsState(emptyList())
    val current = conversations.firstOrNull { it.id == active }
    var draft by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    var sidePanel by rememberSaveable { mutableStateOf("") }
    var workspacePickOpen by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf<String?>(null) }
    val backdrop = rememberMochiBackdrop(MochiDefaults.groupedBackground())
    LaunchedEffect(sidePanel) {
        if (sidePanel != "chats") confirmingDelete = null
    }

    LaunchedEffect(lib.beaconPrompt) {
        lib.beaconPrompt?.let { prompt ->
            draft = prompt
            lib.beaconPrompt = null
        }
    }
    LaunchedEffect(conversations) {
        if (conversations.isNotEmpty() && conversations.none { it.id == active }) {
            val next = conversations.first().id
            active = next
            lib.selectConversation(next)
        }
        if (active.isNotBlank()) lib.ensureHistory(active)
    }
    LaunchedEffect(active) {
        lib.discardStaged()
    }
    val approval = lib.pendingApproval?.takeIf { it.conversationId == active }
    LaunchedEffect(messages.size, lib.agentRunning, approval?.callId) {
        val target = messages.size + (if (lib.agentRunning) 1 else 0) + (if (approval != null) 1 else 0)
        if (target > 0) {
            listState.animateScrollToItem(target)
            //长回答首帧未测完高度，再滚一次
            kotlinx.coroutines.delay(150)
            listState.animateScrollToItem(target)
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            var failed = 0
            uris.forEach { uri -> if (!lib.stageText(uri)) failed++ }
            if (failed > 0) lib.toast.show("有 $failed 个文件读不出来，请换 UTF-8 或 GBK 编码的文本文件")
        }
    }
    fun send() {
        if (lib.agentRunning) return
        val text = draft.trim()
        val files = lib.stagedFiles
        if (text.isEmpty() && files.isEmpty()) return
        draft = ""
        //应用空间文件交给 ImportedFile 接管，这里只清空待发送列表
        lib.stagedFiles = emptyList()
        lib.sendChatAsync(active.ifBlank { null }, text, files) { id ->
            if (active != id) {
                active = id
                lib.selectConversation(id)
            }
        }
    }
    fun startNew() {
        if (lib.agentRunning) return
        scope.launch {
            val conversation = lib.newConversation()
            active = conversation.id
            draft = ""
        }
    }

    val syncAfterDelete: (Conversation) -> Unit = { conversation ->
        scope.launch {
            lib.deleteConversation(conversation.id)
            if (active == conversation.id) active = ""
            confirmingDelete = null
            lib.toast.show("已删除对话")
        }
    }
    val selectConversation: (Conversation) -> Unit = { conversation ->
        active = conversation.id
        lib.selectConversation(conversation.id)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground())) {
        val wide = maxWidth >= 780.dp
        val docked = wide && sidePanel.isNotEmpty()
        Column(Modifier.fillMaxSize()) {
            //顶栏固定在整屏上方，打开右侧面板时按钮不被挤走或遮挡
            MochiTitleBar(
                title = current?.title?.takeIf { it.isNotBlank() } ?: "Beacon",
                subtitle = if (lib.agentRunning) lib.agentPhase ?: "正在处理" else null,
                navigationIcon = { MochiBackButton(onClick = onBack) },
                actions = {
                    MochiBarGroup(navId = "beaconActions") {
                        MochiBarGroupItem({ sidePanel = if (sidePanel == "chats") "" else "chats" }, navId = "chatList", contentKey = conversations.size) {
                            MochiIonicon("chatbubbles-outline", contentDescription = "对话列表")
                        }
                        MochiBarGroupItem({ startNew() }, navId = "chatNew", enabled = !lib.agentRunning) {
                            MochiIonicon("add-outline", contentDescription = "新建对话")
                        }
                        MochiBarGroupItem({ sidePanel = if (sidePanel == "files") "" else "files" }, navId = "chatWorkspace") {
                            MochiIonicon("folder-open-outline", contentDescription = "查看文件")
                        }
                    }
                },
            )
            Row(Modifier.fillMaxWidth().weight(1f)) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.fillMaxSize().mochiBackdropSource(backdrop)) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (messages.isEmpty()) {
                                item("welcome") {
                                    Column(
                                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 26.dp),
                                        verticalArrangement = Arrangement.spacedBy(16.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        MochiIonicon("sparkles-outline", size = 38.dp, tint = MochiTheme.colorScheme.primary)
                                        Text(
                                            "Beacon",
                                            style = MochiTheme.textStyles.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                        )
                                        Text(
                                            "查询本机院校专业数据，也能联网抓取官网公告和招生页面并保存原文；需要写入目录时会先给你确认草稿。导入 txt 后会按内容整理。",
                                            style = MochiTheme.textStyles.subhead,
                                            color = MochiTheme.colorScheme.onSurfaceVariant,
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                        ) {
                                            suggestions.forEach { text ->
                                                MochiChip(text, false, { draft = text })
                                            }
                                        }
                                    }
                                }
                            }
                            items(messages, key = { it.id }) { message ->
                                ChatBubble(message) { url ->
                                    if (url.startsWith("https://")) lib.open(url)
                                    else lib.toast.show("暂不支持打开这个链接")
                                }
                            }
                            if (lib.agentRunning && approval == null) item("running") { RunningRow(lib.agentPhase) }
                            if (approval != null) item("approval:${approval.callId}") { ApprovalCard(lib, approval) }
                            item("tail") { Spacer(Modifier.height(210.dp)) }
                        }
                    }
                    val density = LocalDensity.current
                    val imeOpen = WindowInsets.ime.getBottom(density) > 0
                    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    val barBottom = if (imeOpen) 8.dp else navBottom + 12.dp
                    ChatInput(
                        lib = lib,
                        draft = draft,
                        onDraft = { draft = it },
                        onPick = { picker.launch(arrayOf("text/plain", "text/*", "application/octet-stream")) },
                        onPickWorkspace = { workspacePickOpen = true },
                        onSend = { send() },
                        onStop = {
                            lib.cancelChat()
                            lib.toast.show("已中止")
                        },
                        backdrop = backdrop,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp)
                            .padding(bottom = barBottom).imePadding(),
                    )
                }
                if (docked) {
                    Box(Modifier.width(1.dp).fillMaxHeight().background(MochiTheme.colorScheme.outlineVariant.copy(alpha = .45f)))
                    if (sidePanel == "chats") {
                        ConversationPane(
                            conversations = conversations,
                            activeId = active,
                            confirmingDelete = confirmingDelete,
                            onSelect = selectConversation,
                            onAskDelete = { confirmingDelete = it },
                            onDelete = syncAfterDelete,
                            onNew = { startNew() },
                            onClose = { sidePanel = "" },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            docked = true,
                        )
                    } else {
                        WorkspacePane(
                            lib = lib,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            docked = true,
                            onClose = { sidePanel = "" },
                        )
                    }
                }
            }
        }
        SidePanelOverlay(
            open = !docked && sidePanel == "chats",
            onClose = { sidePanel = "" },
        ) { panelModifier ->
            ConversationPane(
                conversations = conversations,
                activeId = active,
                confirmingDelete = confirmingDelete,
                onSelect = selectConversation,
                onAskDelete = { confirmingDelete = it },
                onDelete = syncAfterDelete,
                onNew = { startNew() },
                onClose = { sidePanel = "" },
                modifier = panelModifier,
            )
        }
        SidePanelOverlay(
            open = !docked && sidePanel == "files",
            onClose = { sidePanel = "" },
        ) { panelModifier ->
            WorkspacePane(
                lib = lib,
                modifier = panelModifier,
                docked = false,
                onClose = { sidePanel = "" },
            )
        }
        SidePanelOverlay(
            open = workspacePickOpen,
            onClose = { workspacePickOpen = false },
        ) { panelModifier ->
            WorkspacePickPane(lib, panelModifier) { workspacePickOpen = false }
        }
    }
}

@Composable
private fun ConversationPane(
    conversations: List<Conversation>,
    activeId: String,
    confirmingDelete: String?,
    onSelect: (Conversation) -> Unit,
    onAskDelete: (String) -> Unit,
    onDelete: (Conversation) -> Unit,
    onNew: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    docked: Boolean = false,
) {
    val colors = MochiTheme.colorScheme
    SidePanelFrame(
        title = "对话",
        onClose = onClose,
        closeNavId = "chatPanelClose",
        modifier = modifier,
        docked = docked,
        actions = { MochiBarButton("新建", onNew, navId = "chatPanelNew") },
    ) {
        if (conversations.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                MochiEmptyState("还没有对话", message = "发一句话或添加文件就会开始新的对话。")
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            ) {
                item("conversations") {
                    MochiListSection {
                        conversations.forEach { conversation ->
                            MochiListRow(
                                conversation.title,
                                subtitle = relativeTime(conversation.updated),
                                checked = conversation.id == activeId,
                                onClick = { onSelect(conversation) },
                                trailing = {
                                    if (confirmingDelete == conversation.id) {
                                        MochiButton(
                                            { onDelete(conversation) },
                                            style = MochiButtonStyle.Tonal,
                                            minHeight = 36.dp,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            colors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
                                                container = colors.errorContainer,
                                                content = colors.error,
                                            ),
                                        ) { Text("确认删除") }
                                    } else {
                                        MochiIconButton(
                                            { onAskDelete(conversation.id) },
                                            size = 38.dp,
                                            style = MochiButtonStyle.Text,
                                        ) {
                                            MochiIonicon(
                                                "trash-outline",
                                                size = 18.dp,
                                                tint = colors.onSurfaceVariant,
                                                contentDescription = "删除对话",
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspacePickPane(lib: Library, modifier: Modifier = Modifier, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    SidePanelFrame(
        title = "从应用空间引用",
        onClose = onClose,
        closeNavId = "workspacePickClose",
        modifier = modifier,
    ) {
        if (lib.workspaceFiles.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                MochiEmptyState("应用空间是空的", message = "先在「我的 → 应用空间」添加文件，或从外部存储导入。")
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            ) {
                item("files") {
                    MochiListSection(footer = "引用的文件不会复制；移除附件或删除对话不会删除应用空间里的原文件。") {
                        lib.workspaceFiles.forEach { file ->
                            val staged = lib.stagedFiles.any { !it.owned && it.workspacePath == file.path }
                            MochiListRow(
                                file.path,
                                subtitle = "${formatBytes(file.size.toInt().coerceAtMost(Int.MAX_VALUE))}，${relativeTime(file.modified)}",
                                value = if (staged) "已添加" else null,
                                enabled = !staged,
                                leading = {
                                    MochiIonicon("document-text-outline", tint = MochiTheme.colorScheme.primary, size = 20.dp)
                                },
                                onClick = {
                                    scope.launch {
                                        if (lib.stageWorkspace(file.path)) {
                                            onClose()
                                        } else {
                                            lib.toast.show("只能引用 512KB 以内的文本文件")
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ApprovalCard(lib: Library, approval: PendingApproval) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val editable = approval.editableJson != null
    var edited by rememberSaveable(approval.callId) {
        mutableStateOf(approval.editableJson?.let(::prettyJson).orEmpty())
    }
    val sources = remember(editable, edited) {
        if (!editable) emptyMap() else runCatching {
            val obj = org.json.JSONObject(edited)
            buildMap {
                obj.optString("catalogUrl").takeIf { it.startsWith("https://") }?.let { put("查看目录", it) }
                obj.optString("planUrl").takeIf { it.startsWith("https://") }?.let { put("查看计划", it) }
            }
        }.getOrDefault(emptyMap())
    }
    var error by remember(approval.callId) { mutableStateOf<String?>(null) }
    fun approve() {
        if (!editable) {
            lib.respondApproval(true)
            return
        }
        val id = approval.programId
        if (id.isNullOrBlank()) {
            error = "缺少项目 ID"
            return
        }
        val original = approval.originalJson?.takeIf { it.isNotBlank() }?.let { Entry(id, it) }
        try {
            val draft = lib.db.gateway.revalidate(original, id, edited)
            error = null
            lib.respondApproval(true, draft.proposed.json)
        } catch (e: Exception) {
            error = e.message ?: "字段格式不正确"
        }
    }
    MochiListCard {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MochiIonicon("alert-circle-outline", size = 20.dp, tint = colors.primary)
                Text("需要审批", style = styles.titleMedium.copy(fontWeight = FontWeight.Bold))
                Spacer(Modifier.weight(1f))
                Text(approval.tool, style = styles.footnote, color = colors.onSurfaceVariant)
            }
            if (approval.permissions.isNotEmpty()) {
                Text(
                    approval.permissions.joinToString("；") {
                        "${BeaconPermissions.label(it.action)}（${it.resource}）"
                    },
                    style = styles.footnote.copy(fontWeight = FontWeight.Medium),
                    color = colors.primary,
                )
            }
            Text(approval.summary, style = styles.titleSmall.copy(fontWeight = FontWeight.Medium))
            if (approval.detail.isNotBlank()) {
                Text(approval.detail, style = styles.footnote, color = colors.onSurfaceVariant)
            }
            Text(approval.hint, style = styles.subhead)
            if (editable) {
                Text(
                    "可以手动批改 JSON，批准后按修改后的内容执行。",
                    style = styles.footnote,
                    color = colors.onSurfaceVariant,
                )
                MochiTextField(
                    edited,
                    { if (it.length <= 1024 * 1024) edited = it },
                    Modifier.fillMaxWidth().heightIn(min = 180.dp),
                    placeholder = "{ ... }",
                    singleLine = false,
                    maxLines = 20,
                    clearButton = false,
                    error = error,
                    textStyle = styles.footnote.copy(fontFamily = FontFamily.Monospace),
                )
                if (sources.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sources.forEach { (label, url) ->
                        MochiButton(
                            { lib.open(url, label) },
                            Modifier.weight(1f),
                            style = MochiButtonStyle.Tonal,
                        ) { Text(label) }
                    }
                }
            }
            if (error != null && !editable) {
                Text(error!!, style = styles.footnote, color = colors.error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MochiButton(
                    { lib.respondApproval(false) },
                    Modifier.weight(1f),
                    style = MochiButtonStyle.Tonal,
                ) { Text("拒绝") }
                MochiButton(
                    { approve() },
                    Modifier.weight(1f),
                    style = MochiButtonStyle.ProminentGlass,
                ) { Text(if (editable) "批准写入" else "批准执行") }
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage, onLink: (String) -> Unit) {
    val colors = MochiTheme.colorScheme
    val user = message.role == "user"
    val failed = message.note == "error"
    val fileNames = remember(message.fileName) {
        message.fileName?.split('\n')?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = if (user) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier
                .widthIn(max = if (user) 540.dp else 760.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(
                    when {
                        failed -> colors.errorContainer
                        user -> colors.primaryContainer
                        else -> colors.surfaceContainerLowest
                    }
                )
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (fileNames.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    fileNames.forEach { name ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            MochiIonicon(
                                "document-text-outline",
                                size = 17.dp,
                                tint = if (failed) colors.onErrorContainer else colors.primary,
                            )
                            Text(
                                name,
                                style = MochiTheme.textStyles.footnote,
                                color = if (failed) colors.onErrorContainer else colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (message.text.isNotBlank()) {
                if (user || failed) {
                    SelectionContainer {
                        Text(
                            message.text,
                            style = MochiTheme.textStyles.body,
                            color = if (failed) colors.onErrorContainer else colors.onPrimaryContainer,
                        )
                    }
                } else {
                    MarkdownText(message.text, onLink, Modifier.fillMaxWidth())
                }
            }
            Text(
                clockTime(message.time),
                style = MochiTheme.textStyles.footnote,
                color = if (failed) colors.onErrorContainer.copy(alpha = .7f) else colors.onSurfaceVariant.copy(alpha = .7f),
            )
        }
    }
}

private fun formatBytes(bytes: Int): String = when {
    bytes >= 1_048_576 -> String.format(Locale.US, "%.2f MB", bytes / 1_048_576f)
    bytes >= 1024 -> String.format(Locale.US, "%.2f KB", bytes / 1024f)
    else -> "$bytes B"
}

@Composable
private fun RunningRow(phase: String?) {
    val colors = MochiTheme.colorScheme
    val transition = rememberInfiniteTransition(label = "runningRow")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(3) { index ->
                val alpha by transition.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(520, delayMillis = index * 150, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "dot$index",
                )
                Box(Modifier.size(6.dp).graphicsLayer { this.alpha = alpha }.background(colors.primary, CircleShape))
            }
        }
        AnimatedContent(
            targetState = phase ?: "正在思考",
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
            label = "phase",
        ) { text ->
            Text(text, style = MochiTheme.textStyles.subhead, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun ChatInput(
    lib: Library,
    draft: String,
    onDraft: (String) -> Unit,
    onPick: () -> Unit,
    onPickWorkspace: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    backdrop: MochiBackdrop,
    modifier: Modifier = Modifier,
) {
    val colors = MochiTheme.colorScheme
    val scope = rememberCoroutineScope()
    val running = lib.agentRunning
    val hasFiles = lib.stagedFiles.isNotEmpty()
    val canSend = !running && (draft.isNotBlank() || hasFiles)
    var attachMenu by remember { mutableStateOf(false) }
    val attachItems = remember {
        persistentListOf(
            MochiItem("从应用空间引用", icon = { tint ->
                MochiIonicon("folder-open-outline", tint = tint, size = 20.dp)
            }),
            MochiItem("从外部存储导入", icon = { tint ->
                MochiIonicon("document-attach-outline", tint = tint, size = 20.dp)
            }),
        )
    }
    var stripFiles by remember { mutableStateOf(lib.stagedFiles) }
    LaunchedEffect(lib.stagedFiles) {
        if (lib.stagedFiles.isNotEmpty()) stripFiles = lib.stagedFiles
    }
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.weight(1f)) {
            MochiGlassSurface(
                modifier = Modifier.matchParentSize(),
                material = MochiTheme.materials.bar,
                backdrop = backdrop,
                cornerRadius = 24.dp,
            ) {}
            Column(
                Modifier.fillMaxWidth().animateContentSize().padding(horizontal = 6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                AnimatedVisibility(
                    visible = hasFiles,
                    enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                    exit = fadeOut(tween(140)) + shrinkVertically(tween(200)),
                ) {
                    AttachmentStrip(lib, stripFiles)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    AnimatedContent(
                        targetState = running,
                        transitionSpec = {
                            (fadeIn(tween(180)) + scaleIn(initialScale = 0.6f)) togetherWith
                                (fadeOut(tween(120)) + scaleOut(targetScale = 0.6f)) using SizeTransform(clip = false)
                        },
                        label = "leadingSlot",
                    ) { busy ->
                        if (busy) {
                            StopDot(onStop)
                        } else {
                            MochiIconDropdown(
                                expanded = attachMenu,
                                onExpandedChange = { attachMenu = it },
                                items = attachItems,
                                onItemClick = { index ->
                                    attachMenu = false
                                    if (index == 0) {
                                        scope.launch {
                                            delay(180)
                                            onPickWorkspace()
                                        }
                                    } else {
                                        onPick()
                                    }
                                },
                                size = 40.dp,
                                colors = MochiDropdownDefaults.dropdownColors(
                                    buttonColor = colors.onSurface.copy(alpha = 0.07f),
                                    buttonContentColor = colors.onSurfaceVariant,
                                ),
                                behavior = MochiDropdownDefaults.iconBehavior(),
                                icon = {
                                    MochiIonicon(
                                        "attach-outline",
                                        size = 21.dp,
                                        tint = colors.onSurfaceVariant,
                                        contentDescription = "添加附件",
                                    )
                                },
                            )
                        }
                    }
                    MochiTextField(
                        draft,
                        { if (it.length <= 4000) onDraft(it) },
                        Modifier.weight(1f),
                        placeholder = "问 Beacon，或让 Beacon 联网查资料",
                        singleLine = false,
                        maxLines = 5,
                        clearButton = false,
                        colors = MochiTextFieldDefaults.colors(
                            container = Color.Transparent,
                            placeholder = colors.onSurfaceVariant.copy(alpha = .7f),
                        ),
                    )
                }
            }
        }
        SendCircleButton(running, canSend, onSend, onStop)
    }
}

@Composable
private fun AttachmentStrip(lib: Library, files: List<StagedFile>) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        files.forEach { file ->
            key(file.workspacePath, file.name) {
                Row(
                    Modifier.width(212.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainer)
                        .padding(start = 8.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(colors.surfaceContainerLowest),
                        contentAlignment = Alignment.Center,
                    ) {
                        MochiIonicon("document-text-outline", size = 19.dp, tint = colors.primary)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            file.name,
                            style = styles.footnote.copy(fontWeight = FontWeight.Medium),
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${file.kind}  ${formatBytes(file.bytes)}",
                            style = styles.footnote,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    MochiIconButton({ lib.removeStaged(file) }, size = 28.dp, style = MochiButtonStyle.Text) {
                        MochiIonicon(
                            "close",
                            size = 14.dp,
                            tint = colors.onSurfaceVariant,
                            contentDescription = "移除 ${file.name}",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StopDot(onStop: () -> Unit) {
    val colors = MochiTheme.colorScheme
    val transition = rememberInfiniteTransition(label = "stopDot")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "pulse",
    )
    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val radius = size.minDimension / 2f * (0.45f + 0.5f * pulse)
            drawCircle(colors.onSurface.copy(alpha = 0.22f * (1f - pulse)), radius = radius)
        }
        MochiIconButton(
            onStop,
            size = 34.dp,
            style = MochiButtonStyle.Filled,
            colors = MochiButtonDefaults.colors(MochiButtonStyle.Filled).copy(
                container = colors.onSurface,
                content = colors.surface,
                pressedContainer = colors.onSurface,
                disabledContainer = colors.onSurface,
                disabledContent = colors.surface,
            ),
        ) {
            MochiIonicon("stop", style = MochiIconStyle.Filled, size = 13.dp, tint = colors.surface, contentDescription = "中止")
        }
    }
}

@Composable
private fun SendCircleButton(
    running: Boolean,
    canSend: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MochiTheme.colorScheme
    val enabled = running || canSend
    val tint by animateColorAsState(
        targetValue = if (enabled) colors.onPrimary else colors.onSurface.copy(alpha = 0.38f),
        animationSpec = tween(200),
        label = "sendTint",
    )
    val ring by rememberInfiniteTransition(label = "sendRing").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "ringAngle",
    )
    Box(modifier.size(48.dp), contentAlignment = Alignment.Center) {
        MochiIconButton(
            onClick = { if (running) onStop() else onSend() },
            enabled = enabled,
            size = 48.dp,
            style = MochiButtonStyle.ProminentGlass,
        ) {
            AnimatedContent(
                targetState = running,
                transitionSpec = {
                    (fadeIn(tween(180)) + scaleIn(initialScale = 0.4f)) togetherWith
                        (fadeOut(tween(100)) + scaleOut(targetScale = 0.4f)) using SizeTransform(clip = false)
                },
                label = "sendIcon",
            ) { busy ->
                MochiIonicon(
                    if (busy) "stop" else "send",
                    style = MochiIconStyle.Filled,
                    size = if (busy) 18.dp else 22.dp,
                    tint = tint,
                    contentDescription = if (busy) "中止" else "发送",
                )
            }
        }
        if (running) {
            Canvas(Modifier.matchParentSize()) {
                val stroke = 2.5.dp.toPx()
                val inset = 3.dp.toPx()
                val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                drawArc(
                    color = colors.onPrimary.copy(alpha = 0.30f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke),
                )
                drawArc(
                    color = colors.onPrimary,
                    startAngle = ring,
                    sweepAngle = 100f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
    }
}

