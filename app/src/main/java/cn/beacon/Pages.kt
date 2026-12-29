package cn.beacon

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.MochiDefaults

@Composable
fun Compare(lib: Library, show: (Program) -> Unit, browse: () -> Unit) {
    val chosen = lib.programs.filter { it.id in lib.compared }
    val colors = MochiTheme.colorScheme
    var metric by rememberSaveable { mutableIntStateOf(0) }
    var year by rememberSaveable { mutableIntStateOf(0) }
    MochiLazyCompactTitleScaffold("项目对比", actions = { MochiBarButton("添加", browse, navId = "add") }) {
        if (chosen.isEmpty()) item {
            MochiEmptyState("选择要对比的专业", message = "点专业右侧的加号，最多可选 4 个项目。",
                action = { MochiButton(browse) { Text("找专业") } })
        } else {
            item {
                MochiListCard {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        MochiSegmentedControl(metric, { metric = it }, persistentListOf("招生计划", "复试线", "录取分析"), Modifier.fillMaxWidth())
                        if (metric == 0) {
                            chosen.groupBy { it.planLabel }.forEach { (label, group) ->
                                Text(label, style = MochiTheme.textStyles.titleMedium)
                                group.distinctBy { if (it.sharedPlan) "${it.year}${it.school}${it.dept}${it.mode}" else it.id }.forEach { p ->
                                    val subject = if (p.sharedPlan) p.college else "${p.name} / ${p.college}"
                                    Bar("${p.year}  ${p.school}  ${p.mode}  $subject", p.plan, group.maxOf { it.plan },
                                        colors.primary) { lib.open(p.planUrl) }
                                }
                            }
                            if (chosen.any { it.sharedPlan }) Text("院系名额由多个专业共享，同院系同学习方式只展示一次。")
                        } else if (metric == 2) {
                            val years = chosen.flatMap { p -> p.admissions.map { it.year } + (p.year - 1) }.distinct().sortedDescending()
                            val active = if (year in years) year else years.first()
                            val entries = chosen.associate { p ->
                                p.id to p.admissions.find { it.year == active && (it.scope == "普通计划" || it.hasStats || it.scores != null) }
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                years.forEach { y -> MochiChip("$y 年", active == y, { year = y }) }
                            }
                            Matrix(chosen, show) {
                                ComparisonRow("院系线", chosen, { p ->
                                    entries[p.id]?.groups?.takeIf { it.isNotEmpty() }?.joinToString(" / ") { it.cutoff.toString() }
                                        ?: p.lines.find { it.year == active && it.label == "专业线" }?.total?.toString() ?: "待收录"
                                }, show)
                                if (entries.values.any { it?.low != null }) {
                                    ComparisonRow("最低分", chosen, { entries[it.id]?.low?.toString() ?: "待收录" }, show)
                                    ComparisonRow("平均分", chosen, { entries[it.id]?.average?.pretty() ?: "待收录" }, show)
                                    ComparisonRow("最高分", chosen, { entries[it.id]?.high?.toString() ?: "待收录" }, show)
                                }
                                if (entries.values.any { it?.scores != null }) {
                                    ComparisonRow("中位数", chosen, { entries[it.id]?.scores?.median?.pretty() ?: "—" }, show)
                                    ComparisonRow("中间50%", chosen, { p -> entries[p.id]?.scores?.let { "${it.q1.pretty()} – ${it.q3.pretty()}" } ?: "—" }, show)
                                }
                                ComparisonRow("报考", chosen, { entries[it.id]?.applicants?.toString() ?: "—" }, show)
                                ComparisonRow("上线率", chosen, { entries[it.id]?.passRate ?: "—" }, show)
                                ComparisonRow("录取", chosen, { p -> entries[p.id]?.let { a ->
                                    a.admitted?.let { if (a.provisional) "拟录取 $it" else "$it" }
                                } ?: "待收录" }, show)
                                ComparisonRow("推免", chosen, { entries[it.id]?.recommended?.toString() ?: "—" }, show)
                                ComparisonRow("推免占比", chosen, { entries[it.id]?.recommendRate ?: "—" }, show)
                                ComparisonRow("报录比", chosen, { entries[it.id]?.ratio ?: "待收录" }, show)
                                if (entries.values.any { it?.conversion != null }) {
                                    ComparisonRow("复试人数", chosen, { entries[it.id]?.interviewed?.toString() ?: "—" }, show)
                                    ComparisonRow("复试录取率", chosen, { entries[it.id]?.conversion ?: "—" }, show)
                                }
                                if (entries.values.any { it?.pass != null }) ComparisonRow("复试合格线", chosen, { entries[it.id]?.pass?.toString() ?: "待收录" }, show)
                            }
                            Text("杭电按一志愿计算报录比和上线率，录取分数含士兵计划。南邮按达国家线人数计算上线率。上交拟录取数据来自学院复试公示。", style = MochiTheme.textStyles.footnote)
                        } else {
                            val years = chosen.flatMap { it.lines }.map { it.year }.distinct().sortedDescending()
                            if (years.isEmpty()) Text("暂无复试线数据")
                            else Matrix(chosen, show) {
                                years.forEach { year ->
                                    ComparisonRow("$year 年", chosen, { p ->
                                        p.lines.find { it.year == year }?.let { "${it.label} ${it.total} 分" } ?: "未收录"
                                    }) { p -> p.lines.find { it.year == year }?.let { lib.open(it.url) } }
                                }
                            }
                        }
                    }
                }
            }
            item {
                MochiListSection(header = "报考条件", footer = "科目代码按目录顺序排列。多组科目对应不同方向，点项目查看详情。") {
                    Box(Modifier.padding(14.dp)) {
                        Matrix(chosen, show) {
                            ComparisonRow("专业", chosen, { "${it.code}\n${it.name}" }, show)
                            ComparisonRow("类型", chosen, { "${it.year} ${it.degree}\n${it.mode}" }, show)
                            ComparisonRow("初试", chosen, { p -> p.exams.joinToString("\n") { it.codes } }, show)
                            ComparisonRow("计划", chosen, { "${it.planLabel}\n${it.plan} 人" }) { lib.open(it.planUrl) }
                        }
                    }
                }
            }
            item {
                MochiListSection(header = "已选项目") {
                    chosen.forEach { p ->
                        MochiListRow(p.name, subtitle = "${p.school}  ${p.college}", onClick = { show(p) }, trailing = {
                            MochiIconButton({ lib.toggle(p, false) }, style = MochiButtonStyle.Text) {
                                MochiIonicon("remove-circle-outline", contentDescription = "移出对比")
                            }
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun Matrix(chosen: List<Program>, show: (Program) -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxOf(maxWidth, 62.dp + 120.dp * chosen.size)
        Column(Modifier.horizontalScroll(rememberScrollState()).width(width)) {
            ComparisonRow("院系", chosen, { "${it.school}\n${it.college}\n${it.name} · ${it.mode}" }, show)
            content()
        }
    }
}

@Composable
private fun ComparisonRow(label: String, chosen: List<Program>, value: (Program) -> String, click: (Program) -> Unit) {
    val styles = MochiTheme.textStyles
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(62.dp), color = MochiTheme.colorScheme.onSurfaceVariant, style = styles.footnote)
        chosen.forEach { p ->
            Box(Modifier.weight(1f).clickable { click(p) }.heightIn(min = 46.dp).padding(7.dp),
                contentAlignment = Alignment.CenterStart) {
                Text(value(p), style = styles.subhead.copy(fontWeight = FontWeight.Medium))
            }
        }
    }
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(MochiTheme.colorScheme.outlineVariant.copy(alpha = .45f)))
}

private data class Document(val school: String, val date: String, val title: String, val category: String, val url: String)

private fun Document.belongsTo(group: String) = group.isEmpty() || category == group ||
    (group == "复试分数线" && category == "报录统计" && school == NJUPT)

private val categories = linkedMapOf(
    "招生目录" to "book-outline", "招生计划" to "calendar-outline",
    "复试分数线" to "analytics-outline", "报录统计" to "stats-chart-outline",
    "复试与录取" to "reader-outline", "院校公告" to "notifications-outline",
    "网页资料" to "document-text-outline"
)

@Composable
fun Documents(lib: Library, wide: Boolean, back: Boolean = false, manage: () -> Unit) {
    val catalog = remember(lib.programs) {
        lib.programs.flatMap { p ->
            listOf(Document(p.school, "${p.year}", "硕士招生专业目录", "招生目录", p.catalogUrl),
                Document(p.school, "${p.year}", p.planLabel, "招生计划", p.planUrl)) +
                p.admissions.map {
                    if (it.published != null || it.survey != null)
                        Document(p.school, "${it.year}", if (p.school == NJUPT) "复试分数线与报录统计" else "硕士报考与录取统计", "报录统计", it.url)
                    else Document(p.school, "${it.year}", p.college + if (it.provisional) "复试结果公示" else "复试细则", "复试与录取", it.url)
                } + p.lines.map { Document(p.school, "${it.year}", it.title, "复试分数线", it.url) }
        }.distinctBy { it.url }
    }
    val saved = remember(lib.documents) {
        lib.documents.map { doc ->
            val category = when (doc.category) {
                "公告" -> "院校公告"
                in categories.keys -> doc.category
                else -> "网页资料"
            }
            Document(doc.school.ifBlank { "未标注学校" }, doc.date, doc.title, category, doc.url)
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var school by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    var categoryOpen by rememberSaveable { mutableStateOf(false) }
    val documents = remember(catalog, saved, school, query) {
        val words = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        (catalog + saved).distinctBy { it.url }.filter { d ->
            val searchable = "${d.date} ${d.school} ${aliases[d.school].orEmpty()} ${d.title} ${d.category}"
            (school.isEmpty() || d.school == school) && words.all { searchable.contains(it, true) }
        }.sortedByDescending { it.date }
    }
    val results = documents.filter { it.belongsTo(category) }
    val colors = MochiTheme.colorScheme
    LaunchedEffect(query, school, category) { list.scrollToItem(0) }
    @Composable fun CategoryList(onPick: () -> Unit = {}) {
        MochiListSection {
            (listOf("") + categories.keys).forEach { name ->
                val count = documents.count { it.belongsTo(name) }
                MochiListRow(name.ifEmpty { "全部资料" }, value = count.toString(),
                    leading = { MochiIonicon(categories[name] ?: "folder-open-outline", tint = colors.primary, size = 21.dp) },
                    checked = category == name, onClick = { category = name; onPick() })
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground())) {
        if (wide) {
            MochiLazyCompactTitleScaffold("资料库", modifier = Modifier.fillMaxWidth(.32f), contentSpacing = 16.dp,
                navigationIcon = if (back) ({ MochiBackButton() }) else null) {
                item { CategoryList() }
                item {
                    MochiListCard {
                        MochiListRow("数据管理", subtitle = "本地导入与资料概况", chevron = true, onClick = manage)
                    }
                }
            }
            Spacer(Modifier.fillMaxHeight().width(1.dp).background(colors.outlineVariant.copy(alpha = .45f)))
        }
        MochiLazyCompactTitleScaffold(
            title = if (wide) category.ifEmpty { "全部资料" } else "资料库",
            modifier = Modifier.fillMaxWidth(), listState = list, contentSpacing = 12.dp,
            actions = { if (!wide) MochiBarButton("管理", manage, navId = "manageData") },
            navigationIcon = if (!wide && back) ({ MochiBackButton() })
                else if (!wide) ({ MochiBarButton("分类", { categoryOpen = true }, navId = "docCategory") }) else null,
            searchBar = { MochiSearchBar(query, { query = it }, placeholder = "资料名称、学校或年份") }
        ) {
            item {
                val schools = remember(catalog, saved) {
                    schoolOptions((catalog + saved).map { it.school }.distinct().sorted(), all = true)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SearchPicker(school.ifBlank { "全部学校" }, schools, school,
                        Modifier.widthIn(max = 230.dp).weight(1f, fill = false)) { school = it }
                    Spacer(Modifier.weight(1f))
                    Text("${results.size} 份资料", style = MochiTheme.textStyles.footnote, color = colors.onSurfaceVariant)
                }
            }
            if (!wide && category.isNotEmpty()) item {
                MochiChip("$category  ×", true, { category = "" })
            }
            if (results.isEmpty()) item {
                MochiEmptyState(if (category == "院校公告" && saved.isEmpty()) "尚未保存院校公告" else "未找到资料",
                    message = "可在院校详情或 Beacon 中联网获取原文并保存到资料库。",
                    action = { MochiButton({ query = ""; category = ""; school = "" }) { Text("全部资料") } })
            }
            results.groupBy { it.date.take(4) }.forEach { (year, docs) ->
                mochiListSection("year:$year", if (year.isBlank()) "已保存网页" else "$year 年  ·  ${docs.size} 份") {
                    rows(docs, key = { it.category + it.url }) { doc ->
                        val date = if (doc.date.length > 4) "  ·  ${doc.date}" else ""
                        MochiListRow(doc.title, subtitle = doc.school + date, onClick = { lib.open(doc.url, doc.title) },
                            leading = { MochiIonicon(categories.getValue(doc.category), tint = colors.primary, size = 21.dp) },
                            trailing = { MochiIonicon("chevron-forward-outline", tint = colors.onSurfaceVariant, size = 17.dp) })
                    }
                }
            }
        }
    }
    SidePanelOverlay(open = categoryOpen, onClose = { categoryOpen = false }) { panelModifier ->
        SidePanelFrame(
            title = "分类",
            onClose = { categoryOpen = false },
            closeNavId = "docCategoryClose",
            modifier = panelModifier,
        ) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                CategoryList { categoryOpen = false }
            }
        }
    }
    }
}

@Composable
fun DataManagement(lib: Library, pick: () -> Unit, openBeacon: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground()), contentAlignment = Alignment.TopCenter) {
        MochiLazyCompactTitleScaffold("数据管理", modifier = Modifier.widthIn(max = 700.dp).fillMaxWidth(),
            navigationIcon = { MochiBackButton() }, contentSpacing = 16.dp) {
            item {
                MochiListSection(header = "本机数据", footer = "院校与专业列表来自数据库实际收录项目；原文资料由内置包、文件导入和 Beacon 联网抓取保存。") {
                    MochiListRow("招生项目", value = "${lib.programs.size} 项", subtitle = "${lib.programs.distinctBy { it.school }.size} 所院校")
                    MochiListRow("已保存资料", value = "${lib.documents.size} 份", subtitle = "资料库中的网页原文")
                    MochiListRow("从本机文件导入", subtitle = "导入 Beacon JSON 数据包", onClick = pick,
                        enabled = !lib.busy, loading = lib.importing, chevron = true)
                    MochiListRow("让 Beacon 联网获取", subtitle = "抓取网页原文，写库前需在对话内审批", chevron = true, onClick = openBeacon)
                }
            }
        }
    }
}
