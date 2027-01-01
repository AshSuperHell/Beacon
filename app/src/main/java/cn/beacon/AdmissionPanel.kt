package cn.beacon

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ui.feice.mochi.basic.*
import ui.feice.mochi.theme.MochiTheme

@Composable
fun StatTile(label: String, value: String, sub: String?, modifier: Modifier = Modifier, accent: Boolean = false) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    Column(
        modifier.clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant.copy(alpha = .4f), RoundedCornerShape(18.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            if (accent) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(colors.primary))
            }
            Text(label, style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = colors.onSurfaceVariant, maxLines = 1)
        }
        Text(
            value,
            style = styles.headlineSmall.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
            color = if (accent) colors.primary else colors.onSurface,
            maxLines = 1,
        )
        if (sub != null) Text(sub, style = styles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MochiTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    Box(
        Modifier.clip(shape)
            .background(if (selected) colors.primary else colors.surfaceContainer)
            .border(1.dp, if (selected) colors.primary else colors.outlineVariant.copy(alpha = .55f), shape)
            .clickable(onClick = onClick)
            .heightIn(min = 42.dp)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MochiTheme.textStyles.subhead.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
            color = if (selected) colors.onPrimary else colors.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
fun ProgramAnalysis(lib: Library, p: Program) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val years = remember(p.admissions) { p.admissions.map { it.year }.distinct().sortedDescending() }
    if (years.isEmpty()) return

    var year by rememberSaveable(p.id) { mutableIntStateOf(years.first()) }
    val safeYear = if (year in years) year else years.first()
    val records = p.admissions.filter { it.year == safeYear }
    var scope by rememberSaveable(p.id) { mutableStateOf("") }
    val entry = records.find { it.scope == scope } ?: records.firstOrNull()

    //箱线图优先取当前口径，缺失年份回退到有分数公示的口径并在行内标明
    val boxRows = years.mapNotNull { y ->
        val list = p.admissions.filter { it.year == y && it.scores != null }
        val chosen = list.find { it.scope == entry?.scope } ?: list.find { it.scope.contains("普通") } ?: list.firstOrNull()
        chosen?.scores?.let { s ->
            chosen.scope to BoxDatum(y, s.min.toDouble(), s.q1, s.median, s.q3, s.max.toDouble(), s.mean, s.count)
        }
    }.sortedBy { it.second.year }.takeLast(5)
    val boxItems = boxRows.map { it.second }

    val yearlyRatios = years.mapNotNull { y ->
        val list = p.admissions.filter { it.year == y && it.ratioValue != null }
        val chosen = list.find { it.scope == entry?.scope } ?: list.firstOrNull()
        chosen?.ratioValue?.let { y to it }
    }.sortedBy { it.first }

    val planHistory = remember(p.id, lib.programs) { yearlyExamPlans(p, lib.programs) }
    val prevPlan = planHistory.lastOrNull { it.first < p.year }?.second
    val planChangeText = if (p.plan != null && prevPlan != null && prevPlan > 0) {
        val diff = p.plan - prevPlan
        if (diff == 0) "同比持平" else "${if (diff > 0) "+" else ""}$diff 人"
    } else "未公布"
    val planChangePct = if (p.plan != null && prevPlan != null && prevPlan > 0) {
        val pct = (p.plan - prevPlan) * 100.0 / prevPlan
        "较 ${p.year - 1} 年 ${if (pct >= 0) "+" else ""}${pct.toInt()}%"
    } else null

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("年份", Modifier.width(52.dp), style = styles.subhead, color = colors.onSurfaceVariant)
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    years.forEach { y -> FilterPill("$y", safeYear == y, { year = y }) }
                }
            }
            if (records.size > 1) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("口径", Modifier.width(52.dp), style = styles.subhead, color = colors.onSurfaceVariant)
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        records.forEach { r -> FilterPill(r.scope, entry?.scope == r.scope, { scope = r.scope }) }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("统考计划（${p.year}）", p.plan?.let { "$it 人" } ?: "未单列", "含推免 ${p.totalPlan ?: "未公布"}", Modifier.weight(1f), true)
                StatTile("推免占比", p.pushFreeShare?.let { "${(it * 100).toInt()}%" } ?: "未公布",
                    p.recommendedPlan?.let { "推免 $it 人" }, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("复试差额比", entry?.retestGapRatio ?: "未公布",
                    entry?.eliminationRate?.let { "淘汰率 $it" }, Modifier.weight(1f))
                StatTile("名额同比变化", planChangeText, planChangePct, Modifier.weight(1f),
                    accent = planChangeText.startsWith("+") || planChangeText.startsWith("-"))
            }
        }

        if (boxItems.isNotEmpty()) {
            CardShell(
                "历年拟录取初试分数分布",
                "analytics-outline",
                "只看最终录取者的初试分，比单看复试线更接近真实门槛；缺失年份回退到有分数公示的口径。",
            ) {
                BoxPlotChart(boxItems)
                Spacer(Modifier.height(4.dp))
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("年份 / 口径", Modifier.weight(1.5f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = colors.onSurfaceVariant)
                        Text("中位数", Modifier.weight(1f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Right), color = colors.onSurfaceVariant)
                        Text("均分", Modifier.weight(1f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Right), color = colors.onSurfaceVariant)
                        Text("最低–最高", Modifier.weight(1.3f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Right), color = colors.onSurfaceVariant)
                    }
                    boxRows.asReversed().forEach { (label, b) ->
                        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .35f)))
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1.5f)) {
                                Text("${b.year} 年", style = styles.bodyLarge.copy(fontWeight = FontWeight.Bold), color = colors.onSurface, maxLines = 1)
                                Text(label, style = styles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                            }
                            Text(b.median.pretty(), Modifier.weight(1f), style = styles.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Right), color = colors.primary, maxLines = 1)
                            Text(b.mean?.pretty() ?: "—", Modifier.weight(1f), style = styles.bodyLarge.copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Right), color = colors.onSurface, maxLines = 1)
                            Text("${b.min.toInt()}–${b.max.toInt()}", Modifier.weight(1.3f), style = styles.bodyLarge.copy(textAlign = TextAlign.Right), color = colors.onSurface, maxLines = 1)
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .35f)))
                }
                if (entry?.scores != null && entry.scores.count < 5) {
                    Text("当前选中年度分数样本仅 ${entry.scores.count} 人，箱线分布参考意义有限。",
                        style = styles.bodySmall, color = colors.error)
                }
            }
        }

        val bands = entry?.bands.orEmpty()
        if (entry != null && bands.isNotEmpty() && bands.all { it.total != null && it.total > 0 }) {
            CardShell("${safeYear} 年各分数段录取率", "bar-chart-outline", "${entry.scope}：判断哪个分数段不再被集中淘汰。") {
                BandRateChart(bands)
            }
        }

        val hasCompetition = entry != null && (entry.applicants != null || entry.interviewed != null ||
            entry.admitted != null || entry.recommended != null || entry.ratio != null)
        if (entry != null && (hasCompetition || yearlyRatios.size >= 2 || entry.groups.isNotEmpty())) {
            CardShell("复试竞争与录取人数", "people-outline", "报录比与差额比只使用同一年、同口径人数；统考录取不含推免。") {
                if (hasCompetition) {
                    if (entry.applicants != null) KeyValueRow("统考报考人数", "${entry.applicants} 人")
                    if (entry.interviewed != null) KeyValueRow("参加复试人数", "${entry.interviewed} 人")
                    if (entry.admitted != null) KeyValueRow("统考实际录取", "${entry.admitted} 人", strong = true)
                    if (entry.recommended != null) KeyValueRow("推免录取", "${entry.recommended} 人")
                    if (entry.ratio != null) KeyValueRow("统考报录比", entry.ratio!!, strong = true)
                    if (entry.retestGapRatio != null) {
                        KeyValueRow("复试差额比", "${entry.retestGapRatio}（淘汰率 ${entry.eliminationRate}）")
                    }
                }
                if (yearlyRatios.size >= 2) {
                    Spacer(Modifier.height(8.dp))
                    Text("历年统考报录比", style = styles.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold))
                    MultiLineChart(listOf(LineSeries("报录比（数值）", yearlyRatios, colors.primary)))
                }
                if (entry.groups.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("${safeYear} 年分方向复试线", style = styles.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold))
                    entry.groups.forEach { g ->
                        KeyValueRow(g.label, "${g.cutoff} 分" + (g.plan?.let { "  ·  计划 $it 人" } ?: ""))
                    }
                }
            }
        }

        if (entry != null && (entry.initialWeight != null || entry.format != null || entry.rule != null || entry.pass != null)) {
            CardShell("初复试权重与录取规则", "reader-outline") {
                if (entry.initialWeight != null) {
                    val w = entry.initialWeight.toFloat()
                    Row(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape)) {
                        Spacer(Modifier.weight(w.coerceAtLeast(0.01f)).fillMaxHeight().background(colors.primary))
                        Spacer(Modifier.weight((100f - w).coerceAtLeast(0.01f)).fillMaxHeight().background(Seafoam))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("初试成绩权重 ${entry.initialWeight}%", style = styles.subhead.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium))
                        Text("复试成绩权重 ${100 - entry.initialWeight}%", style = styles.subhead.copy(fontSize = 16.sp), color = colors.onSurfaceVariant)
                    }
                }
                if (entry.pass != null) KeyValueRow("复试合格线", "${entry.pass} 分")
                entry.format?.let { Text("复试形式：$it", style = styles.bodyLarge) }
                entry.rule?.let { Text(it, style = styles.subhead.copy(lineHeight = 23.sp), color = colors.onSurfaceVariant) }
            }
        }
    }
}
