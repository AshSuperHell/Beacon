package cn.beacon

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.*
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.MochiTheme
import java.util.Locale
import kotlin.math.roundToInt

data class YearCoverage(
    val year: Int,
    val catalog: Float,
    val lines: Float,
    val admissions: Float,
    val detail: Float,
    val score: Float,
) {
    val percent: Int get() = (score * 100).roundToInt()
}

data class SchoolOverview(
    val name: String,
    val programCount: Int,
    val basicFields: List<Pair<String, Boolean>>,
    val basicScore: Float,
    val years: List<YearCoverage>,
    val coveredKinds: Int,
    val index: Float,
) {
    val missingBasic: List<String> get() = basicFields.filterNot { it.second }.map { it.first }
}

private fun catalogComplete(p: Program): Boolean =
    p.dept.isNotBlank() && p.college.isNotBlank() && p.code.isNotBlank() && p.name.isNotBlank() &&
        p.degree.isNotBlank() && p.mode.isNotBlank() && p.plan > 0 && p.catalogUrl.isNotBlank() && p.planUrl.isNotBlank() &&
        p.tracks.isNotEmpty() && p.tracks.all { it.name.isNotBlank() && it.exam.isNotBlank() }

private fun detailAdmission(a: Admission): Boolean =
    a.groups.isNotEmpty() || a.scores != null || a.published != null || a.survey != null || a.bands.isNotEmpty() ||
        a.pass != null || a.firstMax != null || a.retestMax != null || a.format != null || a.rule != null ||
        (a.applicants != null && a.admitted != null) || (a.interviewed != null && a.admitted != null)

//年度完备度 = 目录 35% + 复试线 20% + 录取统计 25% + 录取明细 20%；丰富指数 = 基本信息 15% + 年度均值 55% + 覆盖维度 30%
fun buildSchoolOverview(school: School, allPrograms: List<Program>): SchoolOverview {
    val programs = allPrograms.filter { it.school == school.name }
    val basicFields = buildList {
        add("所在地区" to school.area.isNotBlank())
        add("主管部门" to school.owner.isNotBlank())
        add("院校层次" to school.tier.isNotBlank())
        add("学校标识码" to school.identifier.isNotBlank())
        if (school.tier == "双一流" || school.subjects.isNotBlank()) add("双一流学科" to school.subjects.isNotBlank())
    }
    val basicScore = basicFields.count { it.second }.toFloat() / basicFields.size.coerceAtLeast(1)
    val catalogYears = programs.map { it.year }.toSet()
    val admissionYears = programs.flatMap { p -> p.admissions.map { it.year } }.toSet()
    val lineYears = programs.flatMap { p -> p.lines.map { it.year } }.toSet()
    val years = (catalogYears + admissionYears + lineYears).sortedDescending()
    val coverage = years.map { year ->
        val cohort = programs.filter { it.year == year }.ifEmpty { programs }
        val count = cohort.size.coerceAtLeast(1)
        val catalog = if (year in catalogYears) cohort.count(::catalogComplete).toFloat() / count else 0f
        val lines = cohort.count { p ->
            p.lines.any { it.year == year } || p.admissions.any { it.year == year && it.groups.isNotEmpty() }
        }.toFloat() / count
        val admissions = cohort.count { p -> p.admissions.any { it.year == year } }.toFloat() / count
        val detail = cohort.count { p -> p.admissions.any { it.year == year && detailAdmission(it) } }.toFloat() / count
        val score = 0.35f * catalog + 0.20f * lines + 0.25f * admissions + 0.20f * detail
        YearCoverage(year, catalog, lines, admissions, detail, score)
    }
    val yearAverage = if (coverage.isEmpty()) 0f else coverage.map { it.score }.average().toFloat()
    val coveredKinds = listOf(
        coverage.any { it.catalog > 0f },
        coverage.any { it.lines > 0f },
        coverage.any { it.admissions > 0f },
        coverage.any { it.detail > 0f },
    ).count { it }
    val index = ((0.15f * basicScore + 0.55f * yearAverage + 0.30f * (coveredKinds / 4f)) * 10f).coerceIn(0f, 10f)
    return SchoolOverview(school.name, programs.size, basicFields, basicScore, coverage, coveredKinds, index)
}

private fun oneDecimal(value: Float): String = String.format(Locale.CHINA, "%.1f", value)

private fun pct(value: Float): String = "${(value * 100).roundToInt()}%"

@Composable
fun DataOverview(lib: Library, back: Boolean = true) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val overviews = remember(lib.schools, lib.programs) {
        val bySchool = lib.programs.groupBy { it.school }
        lib.schools.map { school -> buildSchoolOverview(school, bySchool[school.name].orEmpty()) }
            .sortedWith(compareByDescending<SchoolOverview> { it.index }.thenByDescending { it.programCount }.thenBy { it.name })
    }
    val totalPrograms = remember(lib.programs) { lib.programs.size }
    val averageIndex = if (overviews.isEmpty()) 0f else overviews.map { it.index }.average().toFloat()
    MochiLazyCompactTitleScaffold(
        title = "数据总览",
        navigationIcon = if (back) ({ MochiBackButton() }) else null,
        contentSpacing = 16.dp,
    ) {
        item("summary") {
            MochiListSection(
                header = "总览",
                footer = "以学校为单位统计本机数据库中实际收录的数据，新增或补充数据后会自动更新。",
            ) {
                Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(
                        "院校" to "${overviews.size} 所",
                        "招生项目" to "$totalPrograms 项",
                        "平均指数" to oneDecimal(averageIndex),
                    ).forEach { (label, value) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(value, style = styles.titleLarge.copy(fontWeight = FontWeight.Bold), color = colors.primary)
                            Text(label, style = styles.footnote, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (overviews.isEmpty()) item("empty") {
            MochiEmptyState(
                "还没有院校数据",
                message = if (lib.loading) "正在读取本机数据。" else "导入或让 Beacon 补充招生项目后再查看。",
            )
        }
        items(overviews, key = { it.name }) { overview ->
            SchoolOverviewCard(overview)
        }
        item("note") {
            Text(
                "统计口径：年度完备度 = 招生目录 35% + 复试线 20% + 录取统计 25% + 录取明细 20%；数据丰富指数 = 基本信息 15% + 年度完备度均值 55% + 覆盖维度 30%，满分 10 分。",
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                style = styles.footnote,
                color = colors.onSurfaceVariant,
            )
        }
        item("tail") { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun SchoolOverviewCard(overview: SchoolOverview) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    MochiListSection(header = overview.name) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("数据丰富指数", style = styles.footnote, color = colors.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            oneDecimal(overview.index),
                            style = styles.headlineMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.primary,
                        )
                        Text(
                            "/ 10",
                            Modifier.padding(bottom = 4.dp),
                            style = styles.subhead,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "${overview.programCount} 个项目",
                        style = styles.subhead.copy(fontWeight = FontWeight.Medium),
                        color = colors.onSurface,
                    )
                    Text(
                        "${overview.years.size} 个年份，覆盖 ${overview.coveredKinds}/4 类",
                        style = styles.footnote,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            MochiProgressBar(overview.index / 10f, Modifier.fillMaxWidth())
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("基本信息", Modifier.weight(1f), style = styles.subhead.copy(fontWeight = FontWeight.Medium))
                    Text(
                        pct(overview.basicScore),
                        style = styles.footnote.copy(fontWeight = FontWeight.Medium),
                        color = colors.primary,
                    )
                }
                MochiProgressBar(overview.basicScore, Modifier.fillMaxWidth(), height = 5.dp)
                Text(
                    if (overview.missingBasic.isEmpty()) "已填写 ${overview.basicFields.size} 项"
                    else "缺少：${overview.missingBasic.joinToString("、")}",
                    style = styles.footnote,
                    color = colors.onSurfaceVariant,
                )
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .4f)))
            if (overview.years.isEmpty()) {
                Text("还没有年度数据", style = styles.footnote, color = colors.onSurfaceVariant)
            } else {
                overview.years.forEach { year -> YearCoverageRow(year) }
            }
        }
    }
}

@Composable
private fun YearCoverageRow(year: YearCoverage) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${year.year} 年",
                Modifier.width(58.dp),
                style = styles.subhead.copy(fontWeight = FontWeight.Medium),
                color = colors.onSurface,
            )
            MochiProgressBar(year.score, Modifier.weight(1f), height = 5.dp)
            Text(
                "${year.percent}%",
                Modifier.width(46.dp).padding(start = 8.dp),
                style = styles.footnote.copy(fontWeight = FontWeight.Medium),
                color = if (year.score >= 0.8f) colors.primary else colors.onSurfaceVariant,
            )
        }
        Text(
            "目录 ${pct(year.catalog)}  复试线 ${pct(year.lines)}  录取统计 ${pct(year.admissions)}  明细 ${pct(year.detail)}",
            Modifier.padding(start = 58.dp),
            style = styles.footnote,
            color = colors.onSurfaceVariant,
        )
    }
}
