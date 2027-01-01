package cn.beacon

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.*
import ui.feice.mochi.theme.MochiTheme

private data class YearPlans(val year: Int, val exam: Int?, val total: Int?, val rec: Int?)

private fun yearlyPlansOf(p: Program, all: List<Program>): List<YearPlans> =
    all.filter { identityKey(it) == identityKey(p) }
        .groupBy { it.year }
        .entries.sortedBy { it.key }
        .map { (year, rows) ->
            fun sumOf(sel: (Program) -> Int?): Int? = rows.mapNotNull(sel).takeIf { it.isNotEmpty() }?.sum()
            YearPlans(year, sumOf { it.plan }, sumOf { it.totalPlan }, sumOf { it.recommendedPlan })
        }

@Composable
fun ProgramHero(lib: Library, p: Program) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val all = lib.programs
    val spark = remember(p.id, all) { yearlyExamPlans(p, all).takeLast(4) }
    val risks = remember(p.id, all) { programRisks(p, all).take(3) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(Ocean, Color(0xFF194B83))))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("${p.year}  /  ${p.code}  ${p.degree}  ${p.mode}", color = Mist, style = styles.footnote)
            Text(p.name, color = Color.White, style = styles.headlineMedium.copy(fontWeight = FontWeight.Bold))
            Text("${p.school}  ${p.college}", color = Mist, style = styles.subhead)
            Spacer(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(Mist.copy(alpha = .22f)))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1.3f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (p.plan != null) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("${p.plan}", color = Seafoam, style = styles.headlineLarge.copy(fontWeight = FontWeight.Bold))
                            Text(" 人", color = Color.White, style = styles.subhead, modifier = Modifier.padding(bottom = 5.dp))
                        }
                        Text("统考计划" + if (p.planEstimated) "（差额推算）" else "", color = Mist, style = styles.footnote)
                    } else {
                        Text("统考未单独公布", color = Seafoam, style = styles.titleMedium.copy(fontWeight = FontWeight.Bold))
                        Text("官方只给了含推免口径或推免数", color = Mist, style = styles.footnote)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("总计划  ${p.totalPlan ?: "未公布"}", color = Color.White, style = styles.subhead.copy(fontWeight = FontWeight.Medium))
                    Text("推免  ${p.recommendedPlan ?: "未公布"}" +
                        (p.pushFreeShare?.let { "（${(it * 100).toInt()}%）" } ?: ""), color = Mist, style = styles.subhead)
                }
            }
            if (spark.size >= 2) {
                Spacer(Modifier.height(2.dp))
                Text("近年统考名额走势", color = Mist, style = styles.footnote)
                val maxP = spark.maxOf { it.second }.coerceAtLeast(1)
                val minP = spark.minOf { it.second }
                Canvas(Modifier.fillMaxWidth().height(44.dp)) {
                    val path = Path()
                    spark.forEachIndexed { i, item ->
                        val x = size.width * i / (spark.size - 1)
                        val span = (maxP - minP).coerceAtLeast(1)
                        val y = size.height * (0.82f - 0.64f * (item.second - minP).toFloat() / span)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        drawCircle(Seafoam, 3.dp.toPx(), Offset(x, y))
                    }
                    drawPath(path, Seafoam, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                }
                Row(Modifier.fillMaxWidth()) {
                    spark.forEach { (y, n) ->
                        Text("$y: $n", Modifier.weight(1f), color = Mist, style = styles.footnote)
                    }
                }
            }
        }
        if (risks.isNotEmpty() || p.planNote.isNotBlank()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (risks.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        risks.forEach { RiskPill(it.text, it.severe) }
                    }
                }
                if (p.planNote.isNotBlank()) {
                    Text("口径说明：${p.planNote}", style = styles.footnote, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun PlanCell(text: String, modifier: Modifier, strong: Boolean = false, color: Color? = null) {
    val colors = MochiTheme.colorScheme
    Text(
        text,
        modifier,
        style = if (strong) MochiTheme.textStyles.subhead.copy(fontWeight = FontWeight.Bold) else MochiTheme.textStyles.subhead,
        color = color ?: if (strong) colors.primary else colors.onSurface,
        maxLines = 1,
    )
}

@Composable
fun ProgramOverviewTab(lib: Library, p: Program) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val planYears = remember(p.id, lib.programs) { yearlyPlansOf(p, lib.programs) }
    val cohort = remember(p.id, lib.programs) {
        lib.programs.filter { it.year == p.year && it.school == p.school && it.mode == p.mode && it.dept == p.dept }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (planYears.isNotEmpty()) {
            CardShell("招生计划（分口径）", "calendar-outline") {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainer).padding(vertical = 8.dp)) {
                    PlanCell("年份", Modifier.weight(1f).padding(start = 8.dp))
                    PlanCell("统考", Modifier.weight(1f))
                    PlanCell("含推免总计划", Modifier.weight(1.5f))
                    PlanCell("推免", Modifier.weight(1f))
                }
                planYears.asReversed().forEach { r ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        PlanCell("${r.year}", Modifier.weight(1f))
                        PlanCell(r.exam?.toString() ?: "未单列", Modifier.weight(1f), strong = true)
                        PlanCell(r.total?.toString() ?: "—", Modifier.weight(1.5f))
                        PlanCell(r.rec?.toString() ?: "—", Modifier.weight(1f))
                    }
                }
            }
        }

        if (planYears.size >= 2) {
            CardShell("统考与推免名额变化", "bar-chart-outline", "柱顶为当年含推免总计划（或已知计划合计），柱内蓝色为统考名额。") {
                StackedPlanChart(planYears.map { PlanBarYear(it.year, it.exam, it.rec, it.total) })
            }
        }

        if (p.lines.isNotEmpty()) {
            val bestPts = p.lines.mapNotNull { l ->
                if (l.label == "校线") null else l.year to l.total.toDouble()
            }.distinctBy { it.first }.sortedBy { it.first }
            val schoolPts = p.lines.filter { it.label == "校线" }.map { it.year to it.total.toDouble() }.sortedBy { it.first }
            CardShell("复试分数线（分层口径）", "analytics-outline", "优先看院线/专业线，校线只是最低门槛参照。") {
                if (bestPts.size >= 2 || schoolPts.size >= 2) {
                    MultiLineChart(listOf(
                        LineSeries("院线/专业线", bestPts, colors.primary),
                        LineSeries("校线（参照）", schoolPts, colors.onSurfaceVariant, dashed = true),
                    ).filter { it.points.isNotEmpty() })
                }
                p.lines.groupBy { it.year }.entries.sortedByDescending { it.key }.take(5).forEach { (yr, lines) ->
                    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${yr} 年", style = styles.subhead.copy(fontWeight = FontWeight.SemiBold), color = colors.onSurfaceVariant)
                        lines.forEach { line ->
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(line.label, Modifier.weight(1f), style = styles.subhead)
                                    Text("${line.total} 分", style = styles.titleMedium.copy(fontWeight = FontWeight.Bold), color = colors.primary)
                                }
                                if (line.papers.isNotBlank()) {
                                    Text("单科线：${line.papers}", style = styles.footnote, color = colors.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }

        val peers = remember(p.id, cohort) {
            cohort.filter { it.plan != null }.sortedByDescending { it.plan }
                .let { list -> if (p in list.take(5)) list.take(5) else (list.take(4) + p).sortedByDescending { it.plan } }
        }
        if (peers.size >= 2 && p.plan != null) {
            val totalExam = cohort.sumOf { it.plan ?: 0 }
            val maxPlan = peers.maxOf { it.plan ?: 0 }.coerceAtLeast(1)
            CardShell("院内各专业统考名额对比", "bar-chart-outline") {
                peers.forEach { peer ->
                    MetricBar(
                        label = "${peer.code} ${peer.name}" + if (peer.id == p.id) "（当前）" else "",
                        valueLabel = "${peer.plan} 人",
                        fraction = (peer.plan ?: 0).toFloat() / maxPlan,
                        color = if (peer.id == p.id) colors.primary else colors.primary.copy(alpha = .42f),
                        subtitle = if (totalExam > 0 && peer.id == p.id) "占本院同年统考名额 ${(100.0 * peer.plan!! / totalExam).toInt()}%" else null,
                    )
                }
                Text("只统计明确公布统考名额的专业。", style = styles.footnote, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SubjectKindTag(national: Boolean) {
    val colors = MochiTheme.colorScheme
    Box(
        Modifier.clip(RoundedCornerShape(6.dp))
            .background(if (national) colors.primary.copy(alpha = .12f) else colors.surfaceContainer)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(
            if (national) "统考" else "自命题",
            style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.Medium),
            color = if (national) colors.primary else colors.onSurfaceVariant,
        )
    }
}

@Composable
fun ExamSubjectsTab(lib: Library, p: Program) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    var trackIndex by rememberSaveable(p.id) { mutableIntStateOf(0) }
    val track = trackForIndex(p, trackIndex)
    val safeIndex = p.tracks.indexOf(track).coerceAtLeast(0)
    val changeNote = remember(p.id, trackIndex, lib.programs) { examChangeNote(p, lib.programs, safeIndex) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (p.tracks.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                p.tracks.forEachIndexed { i, t ->
                    MochiChip("方向 ${i + 1} · ${t.codes}", i == safeIndex, { trackIndex = i })
                }
            }
        }
        if (changeNote != null) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFFC2660E).copy(alpha = .12f))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ui.feice.mochi.icons.MochiIonicon("warning-outline", tint = Color(0xFFC2660E), size = 19.dp)
                Text(changeNote, style = styles.subhead.copy(fontWeight = FontWeight.SemiBold), color = Color(0xFF9A4F08))
            }
        }

        CardShell("初试科目", "book-outline", subtitle = track.name + if (track.note.isNotBlank()) "" else "") {
            val papers = track.papers
            val slots = slotLabelsFor(papers)
            papers.forEachIndexed { i, paper ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(slots.getOrElse(i) { "科目 ${i + 1}" }, style = styles.footnote, color = colors.onSurfaceVariant)
                        Text(paperTitle(paper), style = styles.subhead.copy(fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(paperCode(paper), style = styles.titleMedium.copy(fontWeight = FontWeight.Bold), color = colors.primary)
                    Spacer(Modifier.width(8.dp))
                    SubjectKindTag(isNationalExam(paper))
                }
            }
            Text("「统考 / 自命题」按科目代码是否属于全国统考科目判定。", style = styles.footnote, color = colors.onSurfaceVariant)
        }

        if (track.note.isNotBlank()) {
            CardShell("复试与同等学力加试", "reader-outline") {
                track.note.split('\n').map { it.trim() }.filter { it.isNotBlank() }.forEach { line ->
                    Text(line, style = styles.subhead)
                }
            }
        }

        val historyRows = remember(p.id, safeIndex, lib.programs) {
            lib.programs.filter { identityKey(it) == identityKey(p) && it.tracks.isNotEmpty() }
                .groupBy { it.year }.entries.sortedBy { it.key }.takeLast(4).map { (yr, rows) ->
                    val base = rows.firstOrNull { it.id == p.id } ?: rows.first()
                    yr to trackForIndex(base, safeIndex, track.name).papers
                }.filter { it.second.isNotEmpty() }
        }
        if (historyRows.size >= 2) {
            CardShell("历年科目对比", "git-compare-outline", "浅橙底色表示该科目代码与上一年相比发生变化。") {
                val labels = slotLabelsFor(track.papers)
                val maxSlot = maxOf(track.papers.size, historyRows.maxOf { it.second.size })
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("科目", Modifier.width(78.dp), style = styles.footnote, color = colors.onSurfaceVariant)
                    historyRows.forEach { (yr, _) ->
                        Text("$yr", Modifier.weight(1f), style = styles.footnote.copy(fontWeight = FontWeight.Medium), color = colors.onSurface)
                    }
                }
                for (slot in 0 until maxSlot) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(labels.getOrElse(slot) { "科目${slot + 1}" }, Modifier.width(78.dp), style = styles.footnote, color = colors.onSurfaceVariant)
                        var prevCode: String? = null
                        historyRows.forEach { (_, papers) ->
                            val code = papers.getOrNull(slot)?.let(::paperCode) ?: "—"
                            val changed = prevCode != null && prevCode != code
                            Box(
                                Modifier.weight(1f).padding(end = 4.dp).clip(RoundedCornerShape(6.dp))
                                    .background(if (changed) Color(0xFFE59A3A).copy(alpha = .18f) else Color.Transparent)
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(code, style = styles.subhead.copy(fontWeight = if (changed) FontWeight.Bold else FontWeight.Normal),
                                    color = if (changed) Color(0xFF9A4F08) else colors.onSurface)
                            }
                            prevCode = if (code != "—") code else prevCode
                        }
                    }
                }
            }
        }
    }
}
