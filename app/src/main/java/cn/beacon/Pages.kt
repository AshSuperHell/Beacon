package cn.beacon

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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
                                p.id to p.admissions.find { it.year == active && (it.scope == "普通计划" || it.published != null) }
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                years.forEach { y -> MochiChip("$y 年", active == y, { year = y }) }
                            }
                            Matrix(chosen, show) {
                                ComparisonRow("院系线", chosen, { p ->
                                    entries[p.id]?.groups?.takeIf { it.isNotEmpty() }?.joinToString(" / ") { it.cutoff.toString() }
                                        ?: p.lines.find { it.year == active && it.label == "专业线" }?.total?.toString() ?: "待收录"
                                }, show)
                                if (entries.values.any { it?.published != null }) {
                                    ComparisonRow("最低分", chosen, { entries[it.id]?.published?.low?.toString() ?: entries[it.id]?.scores?.min?.toString() ?: "待收录" }, show)
                                    ComparisonRow("平均分", chosen, { entries[it.id]?.published?.mean?.toString() ?: "待收录" }, show)
                                    ComparisonRow("最高分", chosen, { entries[it.id]?.published?.high?.toString() ?: entries[it.id]?.scores?.max?.toString() ?: "待收录" }, show)
                                }
                                ComparisonRow("中位数", chosen, { entries[it.id]?.scores?.median?.toString() ?: "待收录" }, show)
                                ComparisonRow("实录", chosen, { entries[it.id]?.admitted?.toString() ?: "待收录" }, show)
                                ComparisonRow("报录比", chosen, { entries[it.id]?.ratio ?: "待收录" }, show)
                                ComparisonRow("复试录取率", chosen, { entries[it.id]?.conversion ?: "待收录" }, show)
                                ComparisonRow("复试合格线", chosen, { entries[it.id]?.pass?.toString() ?: "待收录" }, show)
                            }
                            Text("杭电实录含推免、调剂和士兵计划，成绩含士兵计划，报录比按一志愿计算。上海交大取普通计划。", style = MochiTheme.textStyles.footnote)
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

private data class Document(val year: Int, val school: String, val title: String, val url: String)

@Composable
fun Documents(lib: Library, pick: () -> Unit) {
    val documents = remember(lib.programs) {
        lib.programs.flatMap { p ->
            listOf(Document(p.year, p.school, "硕士招生专业目录", p.catalogUrl),
                Document(p.year, p.school, p.planLabel, p.planUrl)) +
                p.lines.map { Document(it.year, p.school, "复试${it.label}", it.url) } +
                p.admissions.map { Document(it.year, p.school, if (it.published != null) "硕士报考与录取统计" else p.college + "复试与录取", it.url) }
        }.distinctBy { it.url }.sortedByDescending { it.year }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = documents.filter { "${it.year} ${it.school} ${aliases[it.school].orEmpty()} ${it.title}".contains(query.trim(), true) }
    val saved = remember(lib.records, lib.schools) {
        lib.schools.flatMap { school ->
            lib.records[school.url]?.savedNotices().orEmpty().map { school.name to it }
        }
    }.filter { (name, doc) -> "$name ${doc.title} ${doc.date}".contains(query.trim(), true) }
    MochiLazyCompactTitleScaffold("资料库", searchBar = {
        MochiSearchBar(query, { query = it }, placeholder = "学校、年份或公告类型")
    }) {
        if (query.isBlank()) {
            item("manual") { UpdatePanel(lib) }
            CutoffSource.entries.forEach { source ->
                item(source.url) { UpdatePanel(lib, cutoff = source) }
            }
        }
        item {
            MochiListSection(header = "本机数据", footer = "在院校详情页可单独更新该校的研招网公告索引。") {
                MochiListRow("招生项目", value = "${lib.programs.size} 个",
                    subtitle = "${lib.programs.map { it.school }.distinct().size} 所学校，${documents.size} 份资料")
                MochiListRow("从本机文件导入", onClick = pick, enabled = !lib.busy, loading = lib.importing,
                    trailing = { MochiIonicon("download-outline", tint = MochiTheme.colorScheme.primary) })
            }
        }
        if (saved.isNotEmpty()) mochiListSection("notices", "已保存的公告索引") {
            rows(saved) { (name, notice) ->
                MochiListRow(name, value = notice.date, subtitle = notice.title, chevron = true, onClick = { lib.open(notice.url) })
            }
        }
        if (filtered.isEmpty() && saved.isEmpty()) item { MochiEmptyState("未找到资料") }
        if (filtered.isNotEmpty()) mochiListSection("documents", "官方公告") {
            rows(filtered, key = { it.url }) { doc ->
                MochiListRow("${doc.year} 年${doc.title}", subtitle = "${doc.school}   ${android.net.Uri.parse(doc.url).host}",
                    onClick = { lib.open(doc.url) }, trailing = { MochiIonicon("open-outline", size = 18.dp) })
            }
        }
    }
}
