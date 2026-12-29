package cn.beacon

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.*
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.effect.content.*
import ui.feice.mochi.list.*
import ui.feice.mochi.theme.MochiTheme

private const val Missing = "待收录"

fun LazyListScope.analysis(p: Program, lib: Library, year: Int, selectYear: (Int) -> Unit,
                           scope: String, selectScope: (String) -> Unit, metric: Int, selectMetric: (Int) -> Unit) {
    val years = (p.admissions.map { it.year } + p.lines.map { it.year } + (p.year - 1)).distinct().sortedDescending()
    val records = p.admissions.filter { it.year == year }
    val entry = records.find { it.scope == scope } ?: records.firstOrNull()
    val school = p.lines.find { it.year == year }
    if (p.admissions.any { it.hasStats }) {
        item("analysisMetric") {
            MochiSegmentedControl(metric, selectMetric, persistentListOf("录取画像", "竞争分析", "历年趋势"), Modifier.fillMaxWidth())
        }
        if (metric == 2) {
            item("history") { AnnualTrends(p, lib) }
            return
        }
    }
    item("years") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                years.forEach { y -> MochiChip("$y", year == y, { selectYear(y) }) }
            }
            if (records.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                records.forEach { record ->
                    MochiChip(record.scope, entry == record, { selectScope(record.scope) })
                }
            }
        }
    }
    if (entry == null && p.admissions.any { it.hasStats }) {
        if (school != null) item("line") { Threshold(year, school, null, lib) }
        item("unavailable") {
            MochiListSection(header = "$year 年录取统计") {
                MochiListRow("该年度暂无可匹配的报录数据", subtitle = "可切换到其他年份或查看历年趋势。")
            }
        }
        return
    }
    if (entry != null && entry.hasStats) {
        item("report") {
            if (metric == 1) Competition(entry) else Portrait(p, entry, school, lib)
        }
        item("origin") {
            MochiListSection(header = "数据来源") {
                MochiListRow("$year 年" + if (entry.provisional) "复试结果公示" else "报考与录取统计",
                    subtitle = "${entry.survey?.college ?: p.college}  ${p.mode}",
                    chevron = true, onClick = { lib.open(entry.url) })
                if (school != null && school.url != entry.url) MochiListRow("$year 年${school.title}", chevron = true, onClick = { lib.open(school.url) })
            }
        }
        return
    }
    item("threshold") {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 680.dp && entry != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.weight(1f)) { Threshold(year, school, entry, lib) }
                    Box(Modifier.weight(1f)) { Rules(entry) }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Threshold(year, school, entry, lib)
                Rules(entry)
            }
        }
    }
    item("distribution") {
        val scores = entry?.scores
        var expanded by rememberSaveable(year, scope) { mutableStateOf(scores != null) }
        MochiListCard(animateHeight = false) {
            MochiListDisclosure("实际录取考生的初试成绩", expanded, { expanded = it },
                subtitle = "最低分、中位数、中间 50% 区间、最高分",
                value = scores?.let { "样本 ${it.count} 人" } ?: Missing) {
                MochiListRow("最低分", value = scores?.min?.toString() ?: Missing)
                MochiListRow("中位数", value = scores?.median?.pretty() ?: Missing)
                MochiListRow("中间 50% 区间", value = scores?.let { "${it.q1.pretty()} – ${it.q3.pretty()}" } ?: Missing)
                MochiListRow("最高分", value = scores?.max?.toString() ?: Missing)
            }
        }
    }
    item("competition") {
        val hasCounts = listOf(entry?.admitted, entry?.interviewed, entry?.applicants, entry?.recommended).any { it != null }
        var expanded by rememberSaveable(year, scope) { mutableStateOf(hasCounts) }
        MochiListCard(animateHeight = false) {
            MochiListDisclosure("招生与竞争", expanded, { expanded = it },
                subtitle = "统考、推免、报录比、复试录取率", value = if (hasCounts) null else Missing) {
                MochiListRow("统考报考人数", value = entry?.applicants?.toString() ?: Missing)
                MochiListRow("参加复试人数", value = entry?.interviewed?.toString() ?: Missing)
                MochiListRow("统考实际录取", value = entry?.admitted?.toString() ?: Missing)
                MochiListRow("推免录取", value = entry?.recommended?.toString() ?: Missing)
                MochiListRow("统考报录比", value = entry?.ratio ?: Missing)
                MochiListRow("复试录取率", value = entry?.conversion ?: Missing)
            }
        }
    }
    item("analysisSource") {
        MochiListSection(header = "数据来源") {
            if (entry != null) MochiListRow("$year 年${entry.scope}原文", chevron = true, onClick = { lib.open(entry.url) })
            if (school != null) MochiListRow("$year 年${school.title}", chevron = true, onClick = { lib.open(school.url) })
            MochiListRow("${p.year} 年招生专业目录", chevron = true, onClick = { lib.open(p.catalogUrl) })
        }
    }
}

@Composable
private fun Threshold(year: Int, school: Line?, entry: Admission?, lib: Library) {
    MochiListCard {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ChartTitle("$year 年复试门槛", "git-compare-outline")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MochiBlurText("${school?.label ?: "复试线"}   ${school?.total?.let { "$it 分" } ?: Missing}",
                    Modifier.weight(1f).clickable(enabled = school != null) { school?.let { lib.open(it.url) } },
                    color = MochiTheme.colorScheme.primary, style = MochiTheme.textStyles.titleMedium)
                if (school != null) Text("单科  ${school.papers}", color = MochiTheme.colorScheme.onSurfaceVariant,
                    style = MochiTheme.textStyles.footnote)
            }
            if (entry == null || entry.groups.isEmpty()) {
                if (school?.label != "专业线") Text("院系线与方向线待收录", style = MochiTheme.textStyles.subhead)
            } else {
                Text("${entry.scope}，条形长度表示方向线超出校线的分数。",
                    color = MochiTheme.colorScheme.onSurfaceVariant, style = MochiTheme.textStyles.footnote)
                entry.groups.forEach { group ->
                    val diff = school?.let { group.cutoff - it.total }
                    val label = when {
                        diff == null -> ""
                        diff == 0 -> "同校线"
                        diff > 0 -> "高于校线 $diff 分"
                        else -> "低于校线 ${-diff} 分"
                    }
                    Column(Modifier.clickable { lib.open(entry.url) }.padding(vertical = 5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(group.label, Modifier.weight(1f), style = MochiTheme.textStyles.subhead)
                            MochiCounterText(group.cutoff.toLong(), color = MochiTheme.colorScheme.primary,
                                style = MochiTheme.textStyles.titleMedium.copy(fontWeight = FontWeight.Bold)) { "$it 分" }
                        }
                        if (school != null && diff != null && diff > 0) {
                            val limit = entry.groups.maxOf { it.cutoff } - school.total
                            GapBar(diff, limit)
                        }
                        Text(listOfNotNull(group.plan?.let { "计划 $it 人" }, label).joinToString("    "),
                            color = MochiTheme.colorScheme.onSurfaceVariant, style = MochiTheme.textStyles.footnote)
                    }
                }
            }
        }
    }
}

@Composable
private fun Rules(entry: Admission?) {
    MochiListCard {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ChartTitle("复试与录取规则", "reader-outline")
            if (entry?.firstMax != null && entry.retestMax != null) {
                val total = entry.firstMax + entry.retestMax
                Text("综合满分 $total 分", style = MochiTheme.textStyles.titleMedium)
                Row(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Spacer(Modifier.weight(entry.firstMax.toFloat()).fillMaxHeight().background(MochiTheme.colorScheme.primary))
                    Spacer(Modifier.weight(entry.retestMax.toFloat()).fillMaxHeight().background(Seafoam))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("初试 ${entry.firstMax} 分", style = MochiTheme.textStyles.subhead)
                    Text("复试 ${entry.retestMax} 分", style = MochiTheme.textStyles.subhead)
                }
            } else Text("初复试计分方式待收录")
            Text(entry?.format ?: "专业测试与面试要求待收录", style = MochiTheme.textStyles.subhead)
            Text(entry?.pass?.let { "复试合格线 $it 分" } ?: "复试合格线待收录", style = MochiTheme.textStyles.subhead)
            Text(entry?.rule ?: "排序、同分与方向调整规则待收录", style = MochiTheme.textStyles.subhead)
        }
    }
}

@Composable
private fun GapBar(points: Int, limit: Int) {
    val fraction = remember { Animatable(0f) }
    LaunchedEffect(points, limit) { fraction.animateTo(points.toFloat() / limit, tween(500)) }
    Box(Modifier.padding(vertical = 7.dp).fillMaxWidth().height(7.dp).clip(CircleShape)
        .background(MochiTheme.colorScheme.primary.copy(alpha = .09f))) {
        Spacer(Modifier.fillMaxWidth(fraction.value).fillMaxHeight().clip(CircleShape)
            .background(MochiTheme.colorScheme.primary))
    }
}
