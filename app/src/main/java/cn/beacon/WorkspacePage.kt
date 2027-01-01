package cn.beacon

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun workspaceSize(bytes: Long): String = when {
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
    sourcesOnly: Boolean = false,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    var viewing by remember { mutableStateOf<String?>(null) }
    var confirmingDelete by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { lib.refreshWorkspace() }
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
            lib.toast.show(if (ok) "已添加到临时文件（temp）" else "添加失败：文件可能超过 2MB 或无法读取")
        }
    }
    val visibleFiles = remember(lib.workspaceFiles, sourcesOnly) {
        if (sourcesOnly) lib.workspaceFiles.filter { lib.workspace.schoolFolderOf(it.path) != null } else lib.workspaceFiles
    }
    val current = viewing?.let { path -> visibleFiles.firstOrNull { it.path == path } }
    val preview by produceState<Pair<String?, String?>>(null to null, viewing, current?.modified) {
        val path = viewing
        if (path == null) {
            value = null to null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            when {
                SourceReader.isPdf(path) -> null to null
                SourceReader.canExtractText(path) || SourceReader.isLegacyOffice(path) -> try {
                    val text = lib.readWorkspaceExtracted(path)
                        ?: return@withContext null to "文件不存在或无法读取。"
                    if (text.length > 60_000) text.take(60_000) to "文件较长，仅显示前 60000 字；可让 Beacon 分段或按关键词读取全文。"
                    else text to null
                } catch (e: Exception) {
                    null to (e.message ?: "暂不支持预览该文件格式，可用外部应用打开。")
                }
                else -> {
                    val text = lib.workspace.readText(path)
                    when {
                        text == null -> null to "文件不存在或无法读取。"
                        looksBinary(text) -> null to "二进制文件，不能在应用内预览。"
                        text.length > 60_000 -> text.take(60_000) to "文件较长，仅显示前 60000 字；可让 Beacon 分段读取全文。"
                        else -> text to null
                    }
                }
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
                    if (!split && viewing != null) viewing.orEmpty().substringAfterLast('/')
                    else if (sourcesOnly) "资料库（原始文件）" else "应用空间",
                    Modifier.weight(1f),
                    style = styles.titleMedium.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!sourcesOnly) {
                    MochiBarButton(
                        "添加",
                        { picker.launch(arrayOf("*/*")) },
                        navId = "workspaceAdd",
                    )
                }
                MochiBarButton("关闭", onClose, navId = "workspaceClose")
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .45f)))
            if (split) {
                Row(Modifier.fillMaxSize()) {
                    FileTreePane(
                        lib = lib,
                        files = visibleFiles,
                        sourcesOnly = sourcesOnly,
                        selected = viewing,
                        confirmingDelete = confirmingDelete,
                        onSelect = { confirmingDelete = null; viewing = it },
                        onAskDelete = { confirmingDelete = it },
                        onDelete = { deleteFile(it) },
                        modifier = Modifier.width(300.dp).fillMaxHeight(),
                    )
                    Box(Modifier.width(1.dp).fillMaxHeight().background(colors.outlineVariant.copy(alpha = .45f)))
                    FileViewPane(
                        lib = lib,
                        file = current,
                        preview = preview.first to preview.second,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            } else if (viewing == null) {
                FileTreePane(
                    lib = lib,
                    files = visibleFiles,
                    sourcesOnly = sourcesOnly,
                    selected = null,
                    confirmingDelete = confirmingDelete,
                    onSelect = { confirmingDelete = null; viewing = it },
                    onAskDelete = { confirmingDelete = it },
                    onDelete = { deleteFile(it) },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                FileViewPane(
                    lib = lib,
                    file = current,
                    preview = preview.first to preview.second,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun FileTreePane(
    lib: Library,
    files: List<WorkspaceFile>,
    sourcesOnly: Boolean,
    selected: String?,
    confirmingDelete: String?,
    onSelect: (String) -> Unit,
    onAskDelete: (String?) -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val tempFiles = files.filter { lib.workspace.isTempPath(it.path) }
    val schoolGroups = remember(files) {
        files.mapNotNull { f -> lib.workspace.schoolFolderOf(f.path)?.let { it to f } }
            .groupBy({ it.first }, { it.second })
            .toSortedMap()
    }

    var tempExpanded by rememberSaveable { mutableStateOf(true) }
    val schoolExpanded = remember { mutableStateMapOf<String, Boolean>() }

    @Composable
    fun GroupHeader(title: String, count: Int, expanded: Boolean, onToggle: () -> Unit) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onToggle)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MochiIonicon(
                if (expanded) "chevron-down-outline" else "chevron-forward-outline",
                tint = colors.onSurfaceVariant,
                size = 16.dp,
            )
            Text(
                title,
                style = styles.subhead.copy(fontWeight = FontWeight.Medium),
                color = colors.onSurface,
            )
            Text(
                "$count",
                style = styles.footnote,
                color = colors.onSurfaceVariant,
            )
        }
    }

    @Composable
    fun FileItem(file: WorkspaceFile, title: String, subtitle: String, icon: String) {
        val isSelected = file.path == selected
        val confirming = confirmingDelete == file.path
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (isSelected) colors.primary.copy(alpha = .10f) else Color.Transparent)
                .clickable { if (confirming) onAskDelete(null) else onSelect(file.path) }
                .padding(horizontal = 10.dp, vertical = 9.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MochiIonicon(
                    icon,
                    tint = if (isSelected) colors.primary else colors.onSurfaceVariant,
                    size = 20.dp,
                )
                Text(
                    title,
                    Modifier.weight(1f),
                    style = styles.subhead.copy(fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (isSelected) colors.primary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!confirming) {
                    MochiIconButton(
                        { onAskDelete(file.path) },
                        size = 30.dp,
                        style = MochiButtonStyle.Text,
                    ) {
                        MochiIonicon(
                            "trash-outline",
                            size = 15.dp,
                            tint = colors.onSurfaceVariant,
                            contentDescription = "删除文件",
                        )
                    }
                }
            }
            Text(
                subtitle,
                Modifier.padding(start = 28.dp, top = 2.dp),
                style = styles.footnote,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (confirming) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 28.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MochiButton(
                        { onDelete(file.path) },
                        style = MochiButtonStyle.Tonal,
                        minHeight = 30.dp,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        colors = MochiButtonDefaults.colors(MochiButtonStyle.Tonal).copy(
                            container = colors.errorContainer,
                            content = colors.error,
                        ),
                    ) { Text("确认删除", style = styles.footnote) }
                    MochiButton(
                        { onAskDelete(null) },
                        style = MochiButtonStyle.Text,
                        minHeight = 30.dp,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) { Text("取消", style = styles.footnote, color = colors.onSurfaceVariant) }
                }
            }
        }
    }

    fun iconOf(path: String): String = when (SourceReader.extension(path)) {
        "pdf" -> "reader-outline"
        "xls", "xlsx", "csv" -> "grid-outline"
        "doc", "docx", "txt", "md", "json" -> "document-text-outline"
        "jpg", "jpeg", "png", "webp" -> "image-outline"
        else -> "document-outline"
    }

    LazyColumn(
        modifier,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (files.isEmpty()) {
            item("empty") {
                if (sourcesOnly) {
                    MochiEmptyState(
                        "资料库还没有原始文件",
                        message = "在 Beacon 对话中让 AI 下载学校官方 PDF/Excel/Word 原件后，会自动按学校名建文件夹存放到这里。",
                    )
                } else {
                    MochiEmptyState(
                        "应用空间是空的",
                        message = "临时文件放 temp/ 区；学校原始资料按学校名建文件夹存放。",
                    )
                }
            }
        } else {
            if (!sourcesOnly) {
                item("header-temp") {
                    GroupHeader("临时文件（temp）", tempFiles.size, tempExpanded) { tempExpanded = !tempExpanded }
                }
                if (tempExpanded) {
                    items(tempFiles.size, key = { "temp:" + tempFiles[it].path }) { index ->
                        val file = tempFiles[index]
                        FileItem(
                            file = file,
                            title = file.path.removePrefix("${Workspace.TEMP_DIR}/"),
                            subtitle = "${workspaceSize(file.size)}  ·  ${workspaceTime(file.modified)}",
                            icon = iconOf(file.path),
                        )
                    }
                }
            }
            schoolGroups.forEach { (schoolName, schoolFiles) ->
                val expanded = schoolExpanded[schoolName] ?: true
                item("school:$schoolName") {
                    GroupHeader(schoolName, schoolFiles.size, expanded) {
                        schoolExpanded[schoolName] = !expanded
                    }
                }
                if (expanded) {
                    items(schoolFiles.size, key = { "school:$schoolName:" + schoolFiles[it].path }) { index ->
                        val file = schoolFiles[index]
                        val relDir = file.path.removePrefix("$schoolName/").substringBeforeLast('/', "")
                        FileItem(
                            file = file,
                            title = file.path.substringAfterLast('/'),
                            subtitle = "${if (relDir.isBlank()) "原件" else relDir}  ·  ${workspaceSize(file.size)}",
                            icon = iconOf(file.path),
                        )
                    }
                }
            }
        }
    }
}

private fun workspaceMimeType(path: String): String = when (SourceReader.extension(path)) {
    "pdf" -> "application/pdf"
    "doc" -> "application/msword"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xls" -> "application/vnd.ms-excel"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "csv" -> "text/csv"
    "md", "markdown" -> "text/markdown"
    "txt" -> "text/plain"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    else -> "*/*"
}

private fun openInExternalApp(context: Context, lib: Library, file: File, path: String) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        fun viewIntent(type: String?) = Intent(Intent.ACTION_VIEW).apply {
            if (type == null) setData(uri) else setDataAndType(uri, type)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("file", uri)
        }
        val mime = workspaceMimeType(path)
        try {
            context.startActivity(viewIntent(mime))
        } catch (_: ActivityNotFoundException) {
            context.startActivity(viewIntent("*/*"))
        }
    } catch (e: ActivityNotFoundException) {
        lib.toast.show("未找到能打开该格式的外部应用")
    } catch (e: Exception) {
        lib.toast.show("无法唤起外部应用：${e.message ?: "未知错误"}")
    }
}

@Composable
fun SourceFilePreview(
    lib: Library,
    filePath: String?,
    modifier: Modifier = Modifier,
) {
    val diskFile = remember(filePath, lib.workspaceFiles) {
        filePath?.let { lib.workspace.fileFor(it) }
    }
    val current = remember(filePath, lib.workspaceFiles, diskFile?.lastModified()) {
        filePath?.let { path ->
            lib.workspaceFiles.firstOrNull { it.path == path }
                ?: diskFile?.takeIf { it.isFile }?.let { WorkspaceFile(path, it.length(), it.lastModified()) }
        }
    }
    val preview by produceState<Pair<String?, String?>>(null to null, filePath, current?.modified) {
        val path = filePath
        if (path == null) {
            value = null to null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            when {
                SourceReader.isPdf(path) -> null to null
                SourceReader.canExtractText(path) || SourceReader.isLegacyOffice(path) -> try {
                    val text = lib.readWorkspaceExtracted(path)
                        ?: return@withContext null to "文件不存在或无法读取。"
                    if (text.length > 60_000) text.take(60_000) to "文件较长，仅预览前 60000 字；完整内容可用外部应用打开。"
                    else text to null
                } catch (e: Exception) {
                    null to (e.message ?: "暂不支持预览该文件格式，可用外部应用打开。")
                }
                else -> {
                    val text = lib.workspace.readText(path)
                    when {
                        text == null -> null to "文件不存在或无法读取。"
                        looksBinary(text) -> null to "二进制文件，不能在应用内预览。"
                        text.length > 60_000 -> text.take(60_000) to "文件较长，仅预览前段内容。"
                        else -> text to null
                    }
                }
            }
        }
    }
    FileViewPane(lib, current, preview.first to preview.second, modifier)
}

@Composable
private fun FileViewPane(
    lib: Library,
    file: WorkspaceFile?,
    preview: Pair<String?, String?>,
    modifier: Modifier = Modifier,
) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val context = LocalContext.current
    if (file == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MochiIonicon("document-text-outline", size = 44.dp, tint = colors.outlineVariant)
                Text("在左侧选择文件查看内容", style = styles.subhead, color = colors.onSurfaceVariant)
            }
        }
        return
    }
    val parentFolder = file.path.substringBeforeLast('/', "")
    val ext = SourceReader.extension(file.path)
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    file.path.substringAfterLast('/'),
                    style = styles.subhead.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${if (parentFolder.isBlank()) "" else "$parentFolder · "}${workspaceSize(file.size)} · ${workspaceTime(file.modified)}",
                    style = styles.footnote,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            MochiIconButton(
                {
                    val disk = lib.workspace.fileFor(file.path)
                    if (disk != null) openInExternalApp(context, lib, disk, file.path)
                    else lib.toast.show("文件不存在或无法读取")
                },
                size = 38.dp,
                style = MochiButtonStyle.Text,
            ) {
                MochiIonicon(
                    "open-outline",
                    size = 20.dp,
                    tint = colors.primary,
                    contentDescription = "用外部应用打开",
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .35f)))
        val diskFile = remember(file.path, file.modified) { lib.workspace.fileFor(file.path) }
        if (diskFile != null && SourceReader.isPdf(file.path)) {
            PdfPreviewPane(diskFile, Modifier.weight(1f).fillMaxWidth())
            return@Column
        }
        if (diskFile != null && ext in setOf("png", "jpg", "jpeg", "webp", "bmp")) {
            val image by produceState<Bitmap?>(null, diskFile.absolutePath, file.modified) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(diskFile.absolutePath, bounds)
                        val longest = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                        var sample = 1
                        while (longest / sample > 1800) sample *= 2
                        BitmapFactory.decodeFile(diskFile.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                    }.getOrNull()
                }
            }
            val bmp = image
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = file.path,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.White),
                        contentScale = ContentScale.FillWidth,
                    )
                } else {
                    Text("正在加载图片…", style = styles.subhead, color = colors.onSurfaceVariant)
                }
            }
            return@Column
        }
        val body = preview.first
        if (body != null && ext in setOf("md", "markdown")) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                MarkdownText(
                    text = body.ifEmpty { "文件为空。" },
                    onLink = { url -> lib.openWebLink(url) },
                    modifier = Modifier.fillMaxWidth(),
                )
                preview.second?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = styles.footnote, color = colors.onSurfaceVariant)
                }
            }
            return@Column
        }
        if (body != null && ext in setOf("xlsx", "csv") && body.any { it == '\t' || ext == "csv" }) {
            SpreadsheetPreview(
                text = body,
                isCsv = ext == "csv",
                notice = preview.second,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            return@Column
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (ext in setOf("doc", "docx")) {
                Text(
                    "以下为 Word 提取正文预览，表格排版请以原版为准；点右上角按钮可唤起外部应用。",
                    style = styles.footnote,
                    color = colors.onSurfaceVariant,
                )
            }
            if (body != null) {
                val mono = ext == "json"
                SelectionContainer {
                    Text(
                        body.ifEmpty { "文件为空或提取不到文字。" },
                        style = if (mono) styles.body.copy(fontFamily = FontFamily.Monospace) else styles.body,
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
private fun SpreadsheetPreview(text: String, isCsv: Boolean, notice: String?, modifier: Modifier = Modifier) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val rows = remember(text, isCsv) {
        text.lines().filter { it.isNotBlank() }.take(500).map { line ->
            when {
                line.startsWith("===") && line.endsWith("===") -> Triple(true, line.trim('=').trim(), emptyList())
                isCsv -> Triple(false, "", line.split(',').map { it.trim().removeSurrounding("\"") })
                else -> Triple(false, "", line.split('\t'))
            }
        }
    }
    val dataRows = remember(rows) { rows.filter { !it.first }.map { it.third } }
    val maxCols = remember(dataRows) { (dataRows.maxOfOrNull { it.size } ?: 1).coerceIn(1, 24) }
    val colWidths = remember(dataRows, maxCols) {
        (0 until maxCols).map { c ->
            val widest = dataRows.maxOfOrNull { r ->
                r.getOrElse(c) { "" }.take(24).sumOf { ch -> if (ch.code > 127) 2 else 1 }
            } ?: 8
            (widest.coerceIn(14, 44) * 7 + 28).dp
        }
    }
    Column(modifier) {
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState()),
        ) {
            var isFirstRowOfSheet = true
            rows.forEach { (isSection, title, row) ->
                if (isSection) {
                    isFirstRowOfSheet = true
                    Text(
                        title,
                        Modifier.width(colWidths.fold(0.dp) { acc, d -> acc + d })
                            .background(colors.primary.copy(alpha = .08f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        style = styles.subhead.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.primary,
                    )
                } else {
                    Row(Modifier.height(IntrinsicSize.Min)) {
                        for (c in 0 until maxCols) {
                            val cell = row.getOrElse(c) { "" }
                            val header = isFirstRowOfSheet
                            Box(
                                Modifier.width(colWidths[c]).fillMaxHeight()
                                    .background(if (header) colors.surfaceContainer else Color.Transparent)
                                    .border(0.5.dp, colors.outlineVariant.copy(alpha = .5f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    cell,
                                    style = styles.footnote.copy(
                                        fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    color = colors.onSurface,
                                )
                            }
                        }
                    }
                    isFirstRowOfSheet = false
                }
            }
        }
        Text(
            notice ?: "表格预览最多显示前 500 行、24 列；查看完整公式与格式请点右上角用外部应用打开。",
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = styles.footnote,
            color = colors.onSurfaceVariant,
        )
    }
}

private class PdfRendererHolder(file: File) {
    private val pfd: ParcelFileDescriptor? = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }.getOrNull()
    val renderer: PdfRenderer? = runCatching { pfd?.let { PdfRenderer(it) } }.getOrNull()
    private val mutex = Mutex()
    private val bitmaps = LinkedHashMap<Int, Bitmap>(8, 0.75f, true)

    suspend fun render(index: Int): Bitmap? = mutex.withLock {
        val r = renderer ?: return null
        synchronized(bitmaps) { bitmaps[index] }?.let { return it }
        return try {
            val page = r.openPage(index)
            try {
                val width = 1200
                val height = (width.toFloat() * page.height / page.width).toInt().coerceIn(100, 2400)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                synchronized(bitmaps) {
                    bitmaps[index] = bitmap
                    while (bitmaps.size > 6) bitmaps.remove(bitmaps.keys.first())
                }
                bitmap
            } finally {
                runCatching { page.close() }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun close() {
        runCatching { renderer?.close() }
        runCatching { pfd?.close() }
    }
}

@Composable
private fun PdfPreviewPane(file: File, modifier: Modifier = Modifier) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val holder = remember(file.absolutePath, file.lastModified()) { PdfRendererHolder(file) }
    DisposableEffect(holder) {
        onDispose { holder.close() }
    }
    val renderer = holder.renderer
    if (renderer == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("PDF 打开失败，文件可能已损坏。", style = styles.subhead, color = colors.onSurfaceVariant)
        }
        return
    }
    val pageCount = remember(renderer) { renderer.pageCount }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(pageCount, key = { it }) { page ->
            val bitmap by produceState<Bitmap?>(null, holder, page) {
                value = withContext(Dispatchers.IO) { holder.render(page) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val bmp = bitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "第 ${page + 1} 页",
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                            .background(androidx.compose.ui.graphics.Color.White),
                        contentScale = ContentScale.FillWidth,
                    )
                } else {
                    Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
                        Text("正在渲染第 ${page + 1} 页…", style = styles.footnote, color = colors.onSurfaceVariant)
                    }
                }
                Text("第 ${page + 1} / $pageCount 页", style = styles.footnote, color = colors.onSurfaceVariant)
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
