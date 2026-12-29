package cn.beacon

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.*
import ui.feice.mochi.list.*
import ui.feice.mochi.theme.MochiTheme

internal val Admission.low get() = published?.low ?: scores?.min
internal val Admission.high get() = published?.high ?: scores?.max
internal val Admission.average get() = published?.mean?.toDouble() ?: scores?.mean
internal val Admission.provisional get() = scope == "拟录取公示"
internal val Admission.hasStats get() = survey != null || published != null || provisional && scores != null
internal val Admission.passRate get() = percent(survey?.national, applicants)
internal val Admission.recommendRate get() = percent(recommended, admitted)

@Composable
private fun Caption(text: String) {
    Text(text, color = MochiTheme.colorScheme.onSurfaceVariant, style = MochiTheme.textStyles.footnote)
}

@Composable
private fun StatCard(title: String, icon: String, content: @Composable ColumnScope.() -> Unit) {
    MochiListCard {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ChartTitle(title, icon)
            content()
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MochiTheme.textStyles.subhead)
        Text(value, color = MochiTheme.colorScheme.primary, style = MochiTheme.textStyles.titleMedium)
    }
}

@Composable
private fun Progress(ratio: Float) {
    val fraction by animateFloatAsState(ratio.coerceIn(0f, 1f), tween(420), label = "proportion")
    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)
        .background(MochiTheme.colorScheme.outlineVariant.copy(alpha = .35f))) {
        Spacer(Modifier.fillMaxHeight().fillMaxWidth(fraction).clip(CircleShape).background(MochiTheme.colorScheme.primary))
    }
}

@Composable
private fun ScoreRange(a: Admission, low: Int, high: Int) {
    val scores = a.scores
    val middle = scores?.median ?: a.average ?: return
    val styles = MochiTheme.textStyles
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Ocean).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("${a.year}   /   ${if (a.provisional) "拟录取" else "录取"}初试成绩", style = styles.titleMedium, color = Color.White)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("最低分" to "$low", (if (scores != null) "中位数" else "平均分") to middle.pretty(), "最高分" to "$high")
                .forEachIndexed { i, (label, v) ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, style = styles.footnote, color = Mist)
                        Text(v, color = if (i == 1) Seafoam else Color.White,
                            style = styles.headlineMedium.copy(fontWeight = FontWeight.Bold))
                    }
                }
        }
        if (low < high) Canvas(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 6.dp)) {
            fun x(v: Double) = size.width * ((v - low) / (high - low)).toFloat()
            val center = size.height / 2
            drawLine(Mist, Offset(0f, center), Offset(size.width, center), 2.dp.toPx())
            for (edge in listOf(0f, size.width)) drawLine(Mist, Offset(edge, 5.dp.toPx()), Offset(edge, size.height - 5.dp.toPx()), 2.dp.toPx())
            if (scores != null) {
                drawRect(Seafoam.copy(alpha = .45f), Offset(x(scores.q1), 0f),
                    Size(x(scores.q3) - x(scores.q1), size.height))
                drawLine(Seafoam, Offset(x(middle), 0f), Offset(x(middle), size.height), 4.dp.toPx(), StrokeCap.Round)
            } else drawCircle(Seafoam, 6.dp.toPx(), Offset(x(middle), center))
        }
        Text(if (scores != null) "中间 50%   ${scores.q1.pretty()} – ${scores.q3.pretty()} 分    ·    ${scores.count} 人"
            else "成绩含士兵计划，均分按学校公布值取整。", color = Mist, style = styles.footnote)
    }
}

@Composable
private fun BandChart(a: Admission) {
    var rate by rememberSaveable { mutableStateOf(false) }
    val canShowRate = a.bands.all { it.total != null }
    val byRate = rate && canShowRate
    val maxCount = a.bands.maxOf { it.selected }.coerceAtLeast(1)
    StatCard("初试分数段", "bar-chart-outline") {
        if (canShowRate) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MochiChip("拟录取人数", !rate, { rate = false })
            MochiChip("拟录取比例", rate, { rate = true })
        }
        a.bands.forEach { b ->
            val total = b.total ?: 1
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val text = if (byRate) "${b.selected} / $total 人   ${percent(b.selected, total)}" else "${b.selected} 人"
                Metric("${b.start} – ${minOf(b.start + 9, 500)} 分", text)
                Progress(if (byRate) b.selected.toFloat()/total else b.selected.toFloat()/maxCount)
            }
        }
        Caption(if (byRate) "分母为同分段公示复试人数。样本较小，历史比例不能预测个人结果。"
            else "按 10 分分组，仅展示公示中有样本的分数段。")
    }
}

@Composable
internal fun Portrait(p: Program, a: Admission, line: Line?, lib: Library) {
    val low = a.low
    val high = a.high
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (low != null && high != null) ScoreRange(a, low, high)
        StatCard(if (a.provisional) "拟录取概况" else "录取概况", "analytics-outline") {
            line?.let { Metric("${it.year} 年${it.title}", "${it.total} 分") }
            a.groups.forEach { Metric(it.label, "${it.cutoff} 分") }
            a.admitted?.let { Metric(if (a.provisional) "公示拟录取" else "录取总人数", "$it 人") }
            if (a.scores != null) a.average?.let { Metric("初试平均分", "${it.pretty()} 分") }
            a.conversion?.let { Metric("公示拟录取比例", it) }
            if (a.survey != null && a.published == null) {
                a.recommended?.let { Metric("推免人数", "$it 人") }
                Caption("南邮报录表未公布录取初试成绩区间。复试线只表示进入复试的要求。")
            }
            if (a.published != null) {
                if (line != null && a.average != null) {
                    val gap = a.average!! - line.total
                    Metric("均分与复试线之差", "${if (gap > 0) "+" else ""}${gap.pretty()} 分")
                }
                Caption("最低分可能低于普通复试线。统计表不含逐人成绩，无法计算中位数和分数段。")
            }
            if (a.provisional) Caption(if (a.interviewed == null)
                "按拟录取专业汇总，排除标明的专项计划。未录取者缺少专业归属，无法计算分专业复试录取率。"
                else "同学院、专业及学习方式的复试结果公示，共 ${a.interviewed} 人。拟录取结果以最终录取为准。")
        }
        if (a.bands.isNotEmpty()) BandChart(a)
        val outOf = if (p.tracks.first().papers.firstOrNull()?.startsWith("199") == true) 300 else 500
        val goal = lib.goal(outOf)
        StatCard("我的初试目标", "flag-outline") {
            MochiTextField(goal, { s ->
                if (s.isEmpty() || s.length <= 3 && s.toIntOrNull() in 0..outOf) lib.setGoal(outOf, s)
            }, Modifier.fillMaxWidth(), placeholder = "输入预估总分（满分 $outOf）", singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            val v = goal.toIntOrNull()
            if (v != null) {
                fun difference(x: Double): String {
                    val gap = v - x
                    return when {
                        gap > 0 -> "高 ${gap.pretty()} 分"
                        gap < 0 -> "低 ${(-gap).pretty()} 分"
                        else -> "持平"
                    }
                }
                line?.let { Metric("与当年${it.label}相比", difference(it.total.toDouble())) }
                a.groups.forEach { Metric(it.label, difference(it.cutoff.toDouble())) }
                a.scores?.let { Metric("与中位数相比", difference(it.median)) }
                a.average?.let { Metric("与平均分相比", difference(it)) }
                if (low != null && high != null) Metric("在历史范围内的位置", when {
                    v < low -> "低于最低分"
                    v > high -> "高于最高分"
                    else -> "落在区间内"
                })
            }
            Caption("同满分项目共用本机目标分。仅比较历史总分，未考虑科目变化、单科线和复试表现。")
        }
    }
}


@Composable
internal fun Competition(a: Admission) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (a.provisional) {
            StatCard("复试结果", "people-outline") {
                a.interviewed?.let { Metric("公示复试人数", "$it 人") }
                Metric("拟录取人数", "${a.admitted} 人")
                if (a.interviewed != null && a.admitted != null) {
                    Metric("未拟录取人数", "${a.interviewed - a.admitted} 人")
                    Metric("拟录取比例", a.conversion ?: "暂无")
                    Progress(a.admitted.toFloat() / a.interviewed.coerceAtLeast(1))
                    Caption("公示样本有限，分段比例请查看录取画像。")
                } else Caption("未录取者缺少专业代码，无法核算本专业复试人数。")
            }
            return@Column
        }
        val hdu = a.published
        val survey = a.survey
        StatCard("报考与上线", "people-outline") {
            val applicants = a.applicants
            applicants?.let { Metric(if (hdu == null) "报名人数" else "一志愿报考", "$it 人") }
            if (survey != null) {
                Metric(if (hdu != null) "一志愿上线人数" else "达国家线人数", "${survey.national} 人")
                if (applicants != null && survey.national > applicants) {
                    Caption("原表达线人数超过报名人数，本年不计算达线率。")
                } else if (a.passRate != null && applicants != null) {
                    Metric(if (hdu != null) "一志愿上线率" else "国家线达线率", a.passRate!!)
                    Progress(survey.national.toFloat() / applicants)
                }
                survey.qualified?.let { Metric("一志愿达复试线", "$it 人") }
            }
            a.ratio?.let { Metric("一志愿报录比", it) }
            Caption(if (hdu != null) "报录比按一志愿报考和一志愿录取人数计算。达复试线人数与实际参加复试人数可能不同。"
                else "学校未单列一志愿录取人数和实际参加复试人数，因此不推算一志愿报录比或复试录取率。")
        }
        val total = a.admitted ?: 0
        StatCard("录取构成  ·  $total 人", "bar-chart-outline") {
            hdu?.let { Metric("一志愿录取", "${it.firstChoice} 人") }
            a.recommended?.let { n ->
                Metric("推免人数", "$n 人")
                a.recommendRate?.let {
                    Metric("推免占录取总数", it)
                    Progress(n.toFloat() / total)
                }
            }
            hdu?.let { Metric("调剂录取", "${it.transfers} 人") }
            survey?.veterans?.let { Metric("士兵计划", "$it 人") }
            survey?.exempt?.let { Metric("立功免初试", "$it 人") }
            Caption(if (hdu != null) "录取总数含推免、调剂和士兵计划。"
                else "各项人数按原表展示。不同类别可能重叠，不重复相加。")
        }
    }
}

@Composable
internal fun AnnualTrends(p: Program, lib: Library) {
    val records = p.admissions.filter { it.hasStats }.sortedBy { it.year }
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val metrics = linkedMapOf<String, (Admission) -> Int?>(
        "录取" to { it.admitted }, "报考" to { it.applicants },
        "推免" to { it.recommended }, "上线" to { it.survey?.national },
        "调剂" to { it.published?.transfers }
    ).filterValues { metric -> records.count { metric(it) != null } >= 2 }
    var picked by rememberSaveable(p.id) { mutableStateOf("录取") }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (records.count { it.low != null && it.high != null } >= 2) {
            StatCard("历年录取初试成绩", "analytics-outline") {
                val points = records.filter { it.low != null && it.high != null }
                val bottom = points.minOf { it.low!! } - 5
                val top = points.maxOf { it.high!! } + 5
                points.forEach { a ->
                    Column(Modifier.clickable { lib.open(a.url) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Metric("${a.year} 年", "${a.low} – ${a.high} 分    均分 ${a.average?.pretty() ?: "—"}")
                        Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                            fun at(x: Number) = Offset(size.width * (x.toFloat() - bottom) / (top - bottom), size.height / 2)
                            drawLine(colors.outlineVariant.copy(alpha = .3f), at(bottom), at(top), 7.dp.toPx(), StrokeCap.Round)
                            drawLine(colors.primary.copy(alpha = .5f), at(a.low!!), at(a.high!!), 7.dp.toPx(), StrokeCap.Round)
                            a.average?.let { drawCircle(colors.primary, 6.dp.toPx(), at(it)) }
                        }
                    }
                }
                Caption("横条为最低至最高分，圆点为平均分。杭电成绩含士兵计划。")
            }
        }
        if (metrics.isNotEmpty()) StatCard("历年规模", "bar-chart-outline") {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                metrics.keys.forEach { name -> MochiChip(name, name == picked, { picked = name }) }
            }
            val measure = metrics[picked] ?: metrics.values.first()
            val first = records.first().year
            val last = records.last().year
            val maximum = records.mapNotNull(measure).max().coerceAtLeast(1)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (y in first..last) {
                    val a = records.find { it.year == y }
                    val v = a?.let(measure)
                    val height by animateFloatAsState((v ?: 0).toFloat() / maximum, tween(400), label = "annual")
                    Column(Modifier.weight(1f).clickable(enabled = a != null) { a?.let { lib.open(it.url) } },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(v?.toString() ?: "—", style = styles.subhead, color = colors.primary)
                        Box(Modifier.fillMaxWidth(.6f).height(100.dp).clip(RoundedCornerShape(9.dp))
                            .background(colors.outlineVariant.copy(alpha = .2f)), contentAlignment = Alignment.BottomCenter) {
                            Spacer(Modifier.fillMaxWidth().fillMaxHeight(height).clip(RoundedCornerShape(8.dp))
                                .background(if (y == last) colors.primary else colors.primary.copy(alpha = .58f)))
                        }
                        Text("$y", style = styles.footnote)
                    }
                }
            }
            val current = records.last()
            val v = measure(current)
            val prior = records.find { it.year == current.year - 1 }?.let(measure)
            if (v != null && prior != null) {
                val diff = v - prior
                Metric("${current.year} 年同比", when {
                    diff > 0 -> "增加 $diff 人"
                    diff < 0 -> "减少 ${-diff} 人"
                    else -> "持平"
                })
            }
            Caption("单位为人，点柱形查看当年原表。专业代码、科目和培养方向变化会影响年度可比性。")
        }
        if (p.lines.size > 1) Trend(p, lib::open)
        if (metrics.isEmpty() && p.lines.size < 2) Caption("仅收录一个年度，暂不计算趋势。")
    }
}
