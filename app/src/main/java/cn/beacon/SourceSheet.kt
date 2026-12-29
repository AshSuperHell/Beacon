package cn.beacon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import ui.feice.mochi.basic.*
import ui.feice.mochi.list.*
import ui.feice.mochi.theme.MochiTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun savedTime(time: Long) =
    if (time <= 0) "" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(time))

@Composable
fun SourceSheetHost(lib: Library, openBeacon: (String) -> Unit) {
    val sheet = rememberMochiSheetState()
    val request = lib.reader
    var last by remember { mutableStateOf<ReaderRequest?>(null) }
    LaunchedEffect(request) {
        if (request != null) {
            last = request
            sheet.show()
        } else if (last != null) {
            sheet.hide()
        }
    }
    val shown = request ?: last ?: return
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val doc = lib.documents.firstOrNull { it.url == shown.url }
    val catalog = remember(lib.programs, shown.url) { lib.programs.filter { it.catalogUrl == shown.url } }
    val plans = remember(lib.programs, shown.url) { lib.programs.filter { it.planUrl == shown.url } }
    val lines = remember(lib.programs, shown.url) {
        lib.programs.flatMap { p -> p.lines.filter { it.url == shown.url }.map { p to it } }
            .distinctBy { Triple(it.first.school, it.second.year, it.second.total) }
    }
    val admissions = remember(lib.programs, shown.url) {
        lib.programs.flatMap { p -> p.admissions.filter { it.url == shown.url }.map { p to it } }
            .distinctBy { Triple(it.first.school, it.second.year, it.second.scope) }
    }
    val title = shown.title.ifBlank {
        doc?.title.orEmpty().ifBlank {
            if (catalog.isNotEmpty()) "招生专业目录"
            else if (plans.isNotEmpty()) "招生计划"
            else if (lines.isNotEmpty()) "复试线来源"
            else if (admissions.isNotEmpty()) "录取数据来源"
            else "资料原文"
        }
    }
    fun close() {
        sheet.hide()
    }
    MochiSheet(sheet, hideNavigationBar = false, onDismiss = { if (lib.reader == shown) lib.reader = null }) {
        MochiSheetHeader(
            title,
            navigationIcon = { MochiBarButton("关闭", { close() }, navId = "closeSource") },
        )
        MochiSheetContent {
            if (doc != null) {
                val meta = listOf(doc.school, doc.category, doc.date, savedTime(doc.fetchedAt).let { if (it.isBlank()) "" else "保存于 $it" })
                    .filter { it.isNotBlank() }.joinToString("  ·  ")
                if (meta.isNotBlank()) Text(meta, style = styles.footnote, color = colors.onSurfaceVariant)
                Text(doc.url, style = styles.footnote, color = colors.onSurfaceVariant)
                SelectionContainer {
                    Text(doc.text.ifBlank { "页面没有可提取的正文。" }, style = styles.body)
                }
            } else if (catalog.isNotEmpty() || plans.isNotEmpty()) {
                val items = if (catalog.isNotEmpty()) catalog else plans
                Text("本机数据库中这个来源对应的项目，直接展示如下。", style = styles.subhead, color = colors.onSurfaceVariant)
                items.sortedWith(compareByDescending<Program> { it.year }.thenBy { it.dept }.thenBy { it.code })
                    .groupBy { "${it.school} · ${it.year} 年 · ${it.college}" }.forEach { (college, list) ->
                        MochiListSection(header = college) {
                            list.forEach { p ->
                                MochiListRow(
                                    "${p.code} ${p.name}",
                                    subtitle = "${p.degree} · ${p.mode} · ${p.planLabel}",
                                    value = "${p.plan} 人",
                                )
                            }
                        }
                    }
                Text("这是本地已收录的结构化数据；网页原文可在 Beacon 中联网获取后保存。",
                    style = styles.footnote, color = colors.onSurfaceVariant)
            } else if (lines.isNotEmpty()) {
                Text("本机数据库中引用这个来源的复试线如下。", style = styles.subhead, color = colors.onSurfaceVariant)
                lines.take(120).forEach { (p, line) ->
                    MochiListRow(
                        "${p.school} ${p.code} ${p.name}",
                        subtitle = "${line.year} 年${line.title}  ·  单科 ${line.papers}",
                        value = "${line.total} 分",
                    )
                }
            } else if (admissions.isNotEmpty()) {
                Text("本机数据库中引用这个来源的录取统计如下。", style = styles.subhead, color = colors.onSurfaceVariant)
                admissions.take(80).forEach { (p, a) ->
                    val summary = buildString {
                        if (a.applicants != null) append("报考 ${a.applicants}  ")
                        if (a.admitted != null) append("录取 ${a.admitted}  ")
                        if (a.low != null) append("最低 ${a.low}  ")
                        if (a.average != null) append("均分 ${a.average?.pretty()}  ")
                        if (a.high != null) append("最高 ${a.high}")
                    }.trim()
                    MochiListRow(
                        "${p.school} ${p.code} ${p.name}",
                        subtitle = "${a.year} 年 ${a.scope}${if (summary.isBlank()) "" else "  ·  $summary"}",
                        value = a.admitted?.let { "$it 人" } ?: "待补",
                    )
                }
                Text("完整复试细则与成绩分布可在项目详情的录取分析中查看。", style = styles.footnote, color = colors.onSurfaceVariant)
            } else {
                Text("本机尚未保存这个页面的原文。", style = styles.titleMedium.copy(fontWeight = FontWeight.Bold))
                Text(shown.url, style = styles.footnote, color = colors.onSurfaceVariant)
                Text("可以让 Beacon 联网抓取并保存到本机资料库，之后再从这里直接查看。",
                    style = styles.subhead, color = colors.onSurfaceVariant)
                MochiButton(
                    {
                        close()
                        openBeacon("请联网获取并保存这个页面：${shown.url}${if (title.isNotBlank()) "\n页面标题：$title" else ""}")
                    },
                    Modifier.fillMaxWidth(),
                    style = MochiButtonStyle.ProminentGlass,
                ) { Text("让 Beacon 联网获取") }
            }
        }
    }
}
