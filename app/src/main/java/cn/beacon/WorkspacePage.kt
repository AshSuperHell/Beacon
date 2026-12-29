package cn.beacon

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun workspaceSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

private fun workspaceTime(time: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(time))

private fun looksBinary(text: String): Boolean {
    val sample = text.take(4096)
    if (sample.isEmpty()) return false
    if ('\u0000' in sample) return true
    val control = sample.count { it.code < 32 && it != '\n' && it != '\r' && it != '\t' }
    return control > sample.length / 10
}

@Composable
fun WorkspacePane(
    lib: Library,
    modifier: Modifier = Modifier,
    docked: Boolean = false,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    var viewing by remember { mutableStateOf<String?>(null) }
    var confirmingDelete by remember { mutableStateOf<String?>(null) }
    fun deleteFile(path: String) {
        if (lib.deleteWorkspaceFile(path)) {
            if (viewing == path) viewing = null
            lib.toast.show("已删除文件")
        } else {
            lib.toast.show("文件不存在或无法删除")
        }
        if (confirmingDelete == path) confirmingDelete = null
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = lib.addWorkspaceFile(uri)
            lib.toast.show(if (ok) "已添加到应用空间" else "添加失败：文件可能超过 2MB 或无法读取")
        }
    }
    val current = viewing?.let { path -> lib.workspaceFiles.firstOrNull { it.path == path } }
    val preview by produceState<Pair<String?, String?>>(null to null, viewing, current?.modified) {
        val path = viewing
        if (path == null) {
            value = null to null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val text = lib.workspace.readText(path)
            when {
                text == null -> null to "文件不存在或无法读取。"
                looksBinary(text) -> null to "二进制文件，不能在应用内预览。"
                text.length > 60_000 -> text.take(60_000) to "文件较长，仅显示前 60000 字；可让 Beacon 分段读取全文。"
                else -> text to null
            }
        }
    }

    BoxWithConstraints(modifier) {
        val split = maxWidth >= 520.dp
        val shape = if (docked) RoundedCornerShape(0.dp)
        else RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
        val consume = remember { MutableInteractionSource() }
        Column(
            Modifier.fillMaxSize().then(
                if (docked) Modifier else Modifier.shadow(18.dp, shape)
            ).clip(shape).background(MochiDefaults.groupedBackground())
                .clickable(interactionSource = consume, indication = null) {}
        ) {
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(
                    if (docked) WindowInsets(0) else WindowInsets.systemBars
                ).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!split && viewing != null) {
                    MochiBarButton("返回", { viewing = null }, navId = "workspaceBack")
                }
                Text(
                    if (!split && viewing != null) viewing.orEmpty() else "应用空间",
                    Modifier.weight(1f),
                    style = styles.titleMedium.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                MochiBarButton(
                    "添加",
                    { picker.launch(arrayOf("*/*")) },
                    navId = "workspaceAdd",
                )
                MochiBarButton("关闭", onClose, navId = "workspaceClose")
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .45f)))
            if (split) {
                Row(Modifier.fillMaxSize()) {
                    FileTreePane(
                        lib = lib,
                        selected = viewing,
                        confirmingDelete = confirmingDelete,
                        onSelect = { confirmingDelete = null; viewing = it },
                        onAskDelete = { confirmingDelete = it },
                        onDelete = { deleteFile(it) },
                        modifier = Modifier.width(228.dp).fillMaxHeight(),
                    )
                    Box(Modifier.width(1.dp).fillMaxHeight().background(colors.outlineVariant.copy(alpha = .45f)))
                    FileViewPane(
                        file = current,
                        preview = preview.first to preview.second,
                        confirmingDelete = confirmingDelete == current?.path,
                        onAskDelete = { current?.path?.let { confirmingDelete = it } },
                        onDelete = { current?.path?.let { deleteFile(it) } },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            } else if (viewing == null) {
                FileTreePane(
                    lib = lib,
                    selected = null,
                    confirmingDelete = confirmingDelete,
                    onSelect = { confirmingDelete = null; viewing = it },
                    onAskDelete = { confirmingDelete = it },
                    onDelete = { deleteFile(it) },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                FileViewPane(
                    file = current,
                    preview = preview.first to preview.second,
                    confirmingDelete = confirmingDelete == current?.path,
                    onAskDelete = { current?.path?.let { confirmingDelete = it } },
                    onDelete = { current?.path?.let { deleteFile(it) } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun FileTreePane(
    lib: Library,
    selected: String?,
    confirmingDelete: String?,
    onSelect: (String) -> Unit,
    onAskDelete: (String) -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (lib.workspaceFiles.isEmpty()) {
            item("empty") {
                MochiEmptyState(
                    "应用空间是空的",
                    message = "点右上角添加文件，或让 Beacon 写入中间文件。",
                )
            }
        } else {
            item("count") {
                Text(
                    "文件  ·  ${lib.workspaceFiles.size} 个",
                    Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    style = styles.footnote.copy(fontWeight = FontWeight.Medium),
                    color = colors.onSurfaceVariant,
                )
            }
            items(lib.workspaceFiles.size, key = { lib.workspaceFiles[it].path }) { index ->
                val file = lib.workspaceFiles[index]
                val icon = if (file.path.endsWith(".txt", true) || file.path.endsWith(".md", true) ||
                    file.path.endsWith(".json", true)) "document-text-outline" else "document-outline"
                MochiListRow(
                    title = file.path,
                    subtitle = "${workspaceSize(file.size)}  ·  ${workspaceTime(file.modified)}",
                    colors = MochiListDefaults.colors(
                        content = if (file.path == selected) colors.primary else colors.onSurface
                    ),
                    leading = { MochiIonicon(icon, tint = colors.primary, size = 19.dp) },
                    onClick = { onSelect(file.path) },
                    trailing = {
                        if (confirmingDelete == file.path) {
                            MochiButton(
                                { onDelete(file.path) },
                                style = MochiButtonStyle.Tonal,
                                minHeight = 34.dp,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                colors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
                                    container = colors.errorContainer,
                                    content = colors.error,
                                ),
                            ) { Text("确认删除") }
                        } else {
                            MochiIconButton(
                                { onAskDelete(file.path) },
                                size = 34.dp,
                                style = MochiButtonStyle.Text,
                            ) {
                                MochiIonicon(
                                    "trash-outline",
                                    size = 16.dp,
                                    tint = colors.onSurfaceVariant,
                                    contentDescription = "删除文件",
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun FileViewPane(
    file: WorkspaceFile?,
    preview: Pair<String?, String?>,
    confirmingDelete: Boolean,
    onAskDelete: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    if (file == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MochiIonicon("document-text-outline", size = 44.dp, tint = colors.outlineVariant)
                Text("选择文件查看内容", style = styles.subhead, color = colors.onSurfaceVariant)
            }
        }
        return
    }
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(file.path, style = styles.subhead.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${workspaceSize(file.size)}  ·  ${workspaceTime(file.modified)}",
                    style = styles.footnote,
                    color = colors.onSurfaceVariant,
                )
            }
            if (confirmingDelete) {
                MochiButton(
                    onDelete,
                    style = MochiButtonStyle.Tonal,
                    minHeight = 36.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    colors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
                        container = colors.errorContainer,
                        content = colors.error,
                    ),
                ) { Text("确认删除") }
            } else {
                MochiIconButton(onAskDelete, size = 36.dp, style = MochiButtonStyle.Text) {
                    MochiIonicon(
                        "trash-outline",
                        size = 18.dp,
                        tint = colors.onSurfaceVariant,
                        contentDescription = "删除文件",
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .35f)))
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (preview.first != null) {
                val body = preview.first
                if (body != null) SelectionContainer {
                    Text(
                        body.ifEmpty { "文件为空。" },
                        style = styles.body.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
            preview.second?.let { message ->
                Text(message, style = styles.subhead, color = colors.onSurfaceVariant)
            }
            if (preview.first == null && preview.second == null) {
                Text("正在读取文件…", style = styles.subhead, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun WorkspaceOverlay(lib: Library, open: Boolean, onClose: () -> Unit) {
    SidePanelOverlay(open, onClose) { modifier ->
        WorkspacePane(lib = lib, modifier = modifier, docked = false, onClose = onClose)
    }
}
