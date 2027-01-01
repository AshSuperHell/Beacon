package cn.beacon

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme

private fun sourceIcon(path: String): String = when (SourceReader.extension(path)) {
    "pdf" -> "reader-outline"
    "xls", "xlsx", "csv" -> "grid-outline"
    "doc", "docx", "txt", "md", "json" -> "document-text-outline"
    else -> "document-outline"
}

@Composable
fun Documents(
    lib: Library,
    wide: Boolean,
    back: Boolean = false,
    manage: () -> Unit,
    openProgram: (String) -> Unit,
    openSchool: (String) -> Unit,
) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    var scope by rememberSaveable { mutableStateOf("db") }
    var dbQuery by rememberSaveable { mutableStateOf("") }
    var dbSchool by rememberSaveable { mutableStateOf("") }
    var fileQuery by rememberSaveable { mutableStateOf("") }
    var fileSchool by rememberSaveable { mutableStateOf("") }
    var previewPath by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmingDelete by remember { mutableStateOf<String?>(null) }
    val dbListState = rememberLazyListState()
    val fileListState = rememberLazyListState()

    LaunchedEffect(scope) {
        if (scope == "files") lib.refreshWorkspace()
    }

    val sourceFiles = remember(lib.workspaceFiles) {
        lib.workspaceFiles.filter { lib.workspace.schoolFolderOf(it.path) != null }
    }
    val sourceSchools = remember(sourceFiles) {
        sourceFiles.mapNotNull { lib.workspace.schoolFolderOf(it.path) }.distinct().sorted()
    }
    val schoolOptions = remember(lib.schools) {
        schoolOptions(lib.schools.map { it.name }, all = true)
    }

    Box(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground())) {
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.width(if (wide) 272.dp else 228.dp).fillMaxHeight()
                    .background(colors.surface)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (back) MochiBackButton()
                    Text("资料库", style = styles.titleMedium.copy(fontWeight = FontWeight.Bold), maxLines = 1)
                }
                MochiListSection(header = "搜索范围") {
                    MochiListRow(
                        "本地数据库",
                        subtitle = "校情与招生目录",
                        checked = scope == "db",
                        leading = { MochiIonicon("server-outline", tint = colors.primary, size = 20.dp) },
                        onClick = { scope = "db"; confirmingDelete = null },
                    )
                    MochiListRow(
                        "本地源文件",
                        subtitle = "学校文件夹原件",
                        checked = scope == "files",
                        leading = { MochiIonicon("folder-open-outline", tint = colors.primary, size = 20.dp) },
                        onClick = { scope = "files"; confirmingDelete = null },
                    )
                }
                MochiListSection(header = "本地概况") {
                    MochiListRow("招生项目", value = "${lib.programs.size} 项")
                    MochiListRow("校情记录", value = "${lib.schoolProfiles.size} 所")
                    MochiListRow("源文件", value = "${sourceFiles.size} 个")
                }
                MochiListCard {
                    MochiListRow("数据管理", subtitle = "手动增删改查", chevron = true, onClick = manage)
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(colors.outlineVariant.copy(alpha = .45f)))

            if (scope == "db") {
                val words = remember(dbQuery) { dbQuery.trim().split(Regex("\\s+")).filter(String::isNotEmpty) }
                val matchedSchools = remember(lib.schools, words, dbSchool) {
                    lib.schools.filter { s ->
                        (dbSchool.isBlank() || s.name == dbSchool) &&
                            words.all { w -> s.search.contains(w, true) }
                    }
                }
                val matchedPrograms = remember(lib.programs, words, dbSchool) {
                    lib.programs.filter { p ->
                        (dbSchool.isBlank() || p.school == dbSchool) && words.all { w ->
                            val text = "${p.school} ${aliases[p.school].orEmpty()} ${p.area} ${p.year} ${p.dept} ${p.college} ${p.code} ${p.name} ${p.degree} ${p.mode} ${p.plan ?: ""} ${p.tracks.joinToString(" ") { it.name + " " + it.exam }}"
                            text.contains(w, true)
                        }
                    }.groupBy { it.school }.toSortedMap()
                }
                val totalHits = matchedPrograms.values.sumOf { it.size }
                LaunchedEffect(dbQuery, dbSchool) { dbListState.scrollToItem(0) }
                MochiLazyCompactTitleScaffold(
                    title = "本地数据库",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    listState = dbListState,
                    contentSpacing = 12.dp,
                    searchBar = {
                        MochiSearchBar(dbQuery, { dbQuery = it }, placeholder = "学校、专业名、专业代码、学院、科目或年份")
                    },
                ) {
                    item("filter") {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SearchPicker(
                                dbSchool.ifBlank { "全部学校" },
                                schoolOptions,
                                dbSchoolLabel(schoolOptions, dbSchool),
                                Modifier.widthIn(max = 220.dp).weight(1f, fill = false),
                            ) { dbSchool = it }
                            Spacer(Modifier.weight(1f))
                            Text(
                                "${matchedSchools.size} 所院校 · $totalHits 个项目",
                                style = styles.footnote,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    if (dbSchool.isNotBlank()) {
                        item("clearSchool") { MochiChip("$dbSchool  ×", true, { dbSchool = "" }) }
                    }
                    if (matchedSchools.isEmpty() && totalHits == 0) {
                        item("emptyDb") {
                            MochiEmptyState(
                                "数据库中没有匹配内容",
                                message = "数据库只包含已入库的校情与招生项目。如需新学校数据，可让 Beacon 联网查询并申请写入。",
                                action = { MochiButton({ dbQuery = ""; dbSchool = "" }) { Text("清除条件") } },
                            )
                        }
                    }
                    if (matchedSchools.isNotEmpty()) {
                        mochiListSection("schools", "院校校情 · ${matchedSchools.size} 所") {
                            rows(matchedSchools, key = { it.name }) { s ->
                                val count = lib.programs.count { it.school == s.name }
                                MochiListRow(
                                    s.name,
                                    subtitle = listOf(s.location, s.category, s.owner).filter { it.isNotBlank() }.joinToString(" · "),
                                    value = "$count 项",
                                    chevron = true,
                                    leading = { MochiIonicon("school-outline", tint = colors.primary, size = 20.dp) },
                                    onClick = { openSchool(s.name) },
                                )
                            }
                        }
                    }
                    matchedPrograms.forEach { (schoolName, list) ->
                        val shown = list.take(30)
                        mochiListSection("prog:$schoolName", "$schoolName · ${list.size} 个项目") {
                            rows(shown, key = { it.id }) { p ->
                                MochiListRow(
                                    "${p.code} ${p.name}",
                                    subtitle = "${p.college} · ${p.degree} · ${p.mode}",
                                    value = "${p.year} · 统考 ${p.plan?.toString() ?: "未单列"}",
                                    chevron = true,
                                    leading = { MochiIonicon("book-outline", tint = colors.primary, size = 20.dp) },
                                    onClick = { openProgram(p.id) },
                                )
                            }
                            if (list.size > shown.size) {
                                row("more:$schoolName") {
                                    Text(
                                        "其余 ${list.size - shown.size} 个项目请输入更具体的专业名或代码查找",
                                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                        style = styles.footnote,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val words = remember(fileQuery) { fileQuery.trim().split(Regex("\\s+")).filter(String::isNotEmpty) }
                val filteredFiles = remember(sourceFiles, words, fileSchool) {
                    sourceFiles.filter { f ->
                        val schoolFolder = lib.workspace.schoolFolderOf(f.path) ?: return@filter false
                        (fileSchool.isBlank() || schoolFolder == fileSchool) && words.all { w ->
                            f.path.contains(w, true) || SourceReader.extension(f.path).contains(w, true)
                        }
                    }
                }
                val grouped = remember(filteredFiles) { filteredFiles.groupBy { lib.workspace.schoolFolderOf(it.path).orEmpty() }.toSortedMap() }
                LaunchedEffect(fileQuery, fileSchool) { fileListState.scrollToItem(0) }
                MochiLazyCompactTitleScaffold(
                    title = "本地源文件",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    listState = fileListState,
                    contentSpacing = 12.dp,
                    searchBar = {
                        MochiSearchBar(fileQuery, { fileQuery = it }, placeholder = "搜索文件名、学校文件夹、分类或格式（如 pdf）")
                    },
                ) {
                    item("fileFilter") {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SearchPicker(
                                fileSchool.ifBlank { "全部学校文件夹" },
                                schoolOptions(sourceSchools, all = true),
                                fileSchool,
                                Modifier.widthIn(max = 240.dp).weight(1f, fill = false),
                                hint = "搜索学校文件夹",
                            ) { fileSchool = it }
                            Spacer(Modifier.weight(1f))
                            Text("${filteredFiles.size} 个源文件", style = styles.footnote, color = colors.onSurfaceVariant)
                        }
                    }
                    if (fileSchool.isNotBlank()) {
                        item("clearFileSchool") { MochiChip("$fileSchool  ×", true, { fileSchool = "" }) }
                    }
                    if (filteredFiles.isEmpty()) {
                        item("emptyFiles") {
                            MochiEmptyState(
                                if (sourceFiles.isEmpty()) "资料库还没有院校源文件" else "没有匹配的源文件",
                                message = "源文件按学校名文件夹存放在应用空间（<学校名>/<分类>/）。可让 Beacon 下载学校官方 PDF、Word、Excel 原件自动归档到这里。",
                                action = {
                                    if (fileQuery.isNotBlank() || fileSchool.isNotBlank()) {
                                        MochiButton({ fileQuery = ""; fileSchool = "" }) { Text("清除筛选") }
                                    }
                                },
                            )
                        }
                    }
                    grouped.forEach { (schoolName, files) ->
                        mochiListSection("folder:$schoolName", "$schoolName · ${files.size} 个文件") {
                            rows(files, key = { it.path }) { f ->
                                val relDir = f.path.substringAfter("$schoolName/", f.path)
                                    .substringBeforeLast('/', "")
                                val confirming = confirmingDelete == f.path
                                Column(
                                    Modifier.fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        MochiIoniconBox(sourceIcon(f.path))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                f.path.substringAfterLast('/'),
                                                style = styles.body,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                "${if (relDir.isBlank()) "学校文件夹" else relDir} · ${workspaceSize(f.size)}",
                                                style = styles.footnote,
                                                color = colors.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (!confirming) {
                                            MochiBarButton("查看", { previewPath = f.path; confirmingDelete = null }, navId = "view_${f.path.hashCode()}")
                                            MochiIconButton(
                                                { confirmingDelete = f.path },
                                                size = 32.dp,
                                                style = MochiButtonStyle.Text,
                                            ) {
                                                MochiIonicon("trash-outline", tint = colors.onSurfaceVariant, size = 17.dp)
                                            }
                                        }
                                    }
                                    if (confirming) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(top = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            MochiButton(
                                                {
                                                    lib.deleteWorkspaceFile(f.path)
                                                    if (previewPath == f.path) previewPath = null
                                                    confirmingDelete = null
                                                },
                                                style = MochiButtonStyle.Tonal,
                                                minHeight = 34.dp,
                                            ) { Text("确认删除", color = colors.error, style = styles.footnote) }
                                            MochiButton(
                                                { confirmingDelete = null },
                                                style = MochiButtonStyle.Text,
                                                minHeight = 34.dp,
                                            ) { Text("取消", style = styles.footnote, color = colors.onSurfaceVariant) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    SidePanelOverlay(open = previewPath != null, onClose = { previewPath = null }) { panelModifier ->
        SidePanelFrame(
            title = previewPath?.substringAfterLast('/') ?: "源文件预览",
            onClose = { previewPath = null },
            closeNavId = "closeSourceFilePreview",
            modifier = panelModifier,
        ) {
            SourceFilePreview(lib, previewPath, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun MochiIoniconBox(icon: String) {
    val colors = MochiTheme.colorScheme
    Box(
        Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(colors.primary.copy(alpha = .10f)),
        contentAlignment = Alignment.Center,
    ) {
        MochiIonicon(icon, tint = colors.primary, size = 20.dp)
    }
}

private fun dbSchoolLabel(options: List<PickOption>, selected: String): String =
    options.firstOrNull { it.id == selected }?.title ?: selected
