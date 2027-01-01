package cn.beacon

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.theme.MochiTheme
import java.util.Locale

private val TransferGreen = Color(0xFF46B393)
private val TransferAmber = Color(0xFFD98A1F)

private fun fmtOne(v: Double?): String = v?.let { String.format(Locale.US, "%.1f", it).removeSuffix(".0") } ?: "—"

private fun percentText(part: Int?, total: Int?): String? =
    if (part == null || total == null || total <= 0 || part !in 0..total) null else String.format(Locale.US, "%.1f%%", 100.0 * part / total)

@Composable
private fun TransferSourceCard(lib: Library, p: Program, transferMap: Map<Int, Admission>) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val sourceYears = transferMap.keys.filter { y -> transferMap[y]?.sources?.isNotEmpty() == true }
    if (sourceYears.isEmpty()) return

    var selectedYear by rememberSaveable(p.id) { mutableIntStateOf(sourceYears.first()) }
    val activeYear = if (selectedYear in sourceYears) selectedYear else sourceYears.first()
    var expanded by rememberSaveable(p.id, activeYear) { mutableStateOf(false) }

    val sources = remember(transferMap, activeYear) {
        transferMap[activeYear]?.sources.orEmpty().sortedByDescending { it.count }
    }
    val sampleTotal = sources.sumOf { it.count }
    val selfCode = remember(lib.schools, p.school) {
        lib.schools.firstOrNull { it.name == p.school }?.identifier?.takeLast(5).orEmpty()
    }
    val selfCount = sources.firstOrNull { it.code == selfCode }?.count ?: 0
    val count985 = sources.filter { SOURCE_UNIT_INFO[it.code]?.tier == "985" }.sumOf { it.count }
    val count211 = sources.filter { SOURCE_UNIT_INFO[it.code]?.tier == "211" }.sumOf { it.count }
    val otherCount = (sampleTotal - count985 - count211).coerceAtLeast(0)
    val eliteCount = count985 + count211

    CardShell(
        "调剂生一志愿来源学校",
        "school-outline",
        "调入本专业的调剂生，一志愿原来报考的是哪些学校（按单位代码聚合，不含个人信息）。",
    ) {
        if (sourceYears.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                sourceYears.forEach { y ->
                    FilterPill("$y 年", activeYear == y) { selectedYear = y }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainer)
                .padding(horizontal = 14.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${sources.size} 所", style = styles.headlineSmall.copy(fontSize = 23.sp, fontWeight = FontWeight.Bold), color = colors.onSurface, maxLines = 1)
                Text("来源招生单位", style = styles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
            }
            Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(percentText(eliteCount, sampleTotal) ?: "—", style = styles.headlineSmall.copy(fontSize = 23.sp, fontWeight = FontWeight.Bold), color = colors.primary, maxLines = 1)
                Text("985/211 来源 · $eliteCount 人", style = styles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
            }
            if (selfCode.isNotBlank()) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${selfCount} 人", style = styles.headlineSmall.copy(fontSize = 23.sp, fontWeight = FontWeight.Bold), color = TransferGreen, maxLines = 1)
                    Text("本校回流 ${percentText(selfCount, sampleTotal) ?: "—"}", style = styles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape)) {
                if (count985 > 0) Spacer(Modifier.weight(count985.toFloat()).fillMaxHeight().background(colors.primary))
                if (count211 > 0) Spacer(Modifier.weight(count211.toFloat()).fillMaxHeight().background(Seafoam))
                if (otherCount > 0) Spacer(Modifier.weight(otherCount.toFloat()).fillMaxHeight().background(colors.outlineVariant.copy(alpha = .55f)))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                listOf(
                    Triple("985：$count985 人", colors.primary, count985),
                    Triple("211：$count211 人", Seafoam, count211),
                    Triple("其他：$otherCount 人", colors.outlineVariant, otherCount),
                ).forEach { (text, c, _) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(c))
                        Text(text, style = styles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))

        val shown = if (expanded) sources else sources.take(10)
        val maxCount = sources.maxOf { it.count }.coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shown.forEachIndexed { index, src ->
                val info = SOURCE_UNIT_INFO[src.code]
                val name = info?.name ?: "招生单位代码 ${src.code}"
                val tier = info?.tier.orEmpty()
                val share = percentText(src.count, sampleTotal) ?: ""
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceContainer.copy(alpha = .55f)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape)
                                .background(if (index < 3) colors.primary else colors.outlineVariant.copy(alpha = .35f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${index + 1}",
                                style = styles.bodySmall.copy(fontWeight = FontWeight.Bold),
                                color = if (index < 3) colors.onPrimary else colors.onSurface,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(name, style = styles.bodyLarge.copy(fontWeight = FontWeight.Medium), color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (tier == "985" || tier == "211") {
                                    Box(
                                        Modifier.clip(RoundedCornerShape(5.dp))
                                            .background(if (tier == "985") colors.primary.copy(alpha = .13f) else Seafoam.copy(alpha = .18f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text(tier, style = styles.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), color = if (tier == "985") colors.primary else Color(0xFF267A6B))
                                    }
                                }
                            }
                            Text(
                                if (src.code == selfCode) "${src.code} · 本校" else src.code,
                                style = styles.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${src.count} 人", style = styles.bodyLarge.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), color = colors.primary, maxLines = 1)
                            Text(share, style = styles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                        }
                    }
                    Box(
                        Modifier.padding(horizontal = 14.dp).padding(bottom = 8.dp)
                            .fillMaxWidth((src.count.toFloat() / maxCount).coerceIn(0.02f, 1f))
                            .height(4.dp).clip(CircleShape).background(colors.primary.copy(alpha = .45f)),
                    )
                }
            }
        }

        if (sources.size > 10) {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(colors.primary.copy(alpha = .09f))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (expanded) "收起，只看前 10 所" else "展开全部 ${sources.size} 个来源单位",
                    style = styles.subhead.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.primary,
                )
            }
        }

        Text(
            "$activeYear 年调剂待录取名单普通计划样本共 $sampleTotal 人（取准考证号前 5 位对应的一志愿报考单位，剔除士兵等专项）。",
            style = styles.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
fun ProgramTransferTab(lib: Library, p: Program) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles

    val transferMap = remember(p.admissions) {
        p.admissions.filter { it.scope.contains("调剂") }
            .groupBy { it.year }
            .mapValues { (_, list) ->
                list.firstOrNull { it.scope == "调剂" } ?: list.firstOrNull { it.scores != null } ?: list.first()
            }
            .toSortedMap(reverseOrder())
    }
    val firstRecordMap = remember(p.admissions) {
        p.admissions.filter { it.scope.contains("一志愿") }
            .groupBy { it.year }
            .mapValues { (_, list) -> list.firstOrNull { it.admitted != null } ?: list.first() }
    }

    if (transferMap.isEmpty()) {
        MochiEmptyState(
            "暂未收录调剂统计",
            message = "本机暂无该专业的调剂录取人数或分数公示数据。可让 Beacon 查询学校年度报考录取统计或调剂公示后写入。",
        )
        return
    }

    fun firstCount(year: Int): Int? {
        firstRecordMap[year]?.admitted?.let { return it }
        val transfer = transferMap[year]?.admitted ?: return null
        val other = p.admissions.filter { it.year == year && !it.scope.contains("调剂") && it.admitted != null }
        return other.firstOrNull { it.scope == "全口径" }?.admitted?.let { (it - transfer).coerceAtLeast(0) }
    }

    val years = transferMap.keys.toList()
    val latestYear = years.first()
    val latestTj = transferMap.getValue(latestYear)
    val latestFirst = firstCount(latestYear)
    val latestTotal = if (latestFirst != null && latestTj.admitted != null) latestFirst + latestTj.admitted!! else null
    val latestShare = percentText(latestTj.admitted, latestTotal)

    val totalTransfer = transferMap.values.sumOf { it.admitted ?: 0 }
    val knownTransferYears = transferMap.values.count { it.admitted != null }

    val compareRows = years.mapNotNull { y ->
        val tjS = transferMap[y]?.scores
        val fcS = firstRecordMap[y]?.scores ?: p.admissions.firstOrNull { it.year == y && it.scope == "全口径" }?.scores
        if (tjS != null && fcS != null) Triple(y, fcS.median, tjS.median) else null
    }
    val diffYear = compareRows.firstOrNull()
    val diffValue = diffYear?.let { val d = it.third - it.second; if (kotlin.math.abs(d) < 0.05) "持平" else "${if (d > 0) "+" else ""}${d.pretty()} 分" } ?: "—"

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(
                    "最新调剂（${latestYear}）",
                    latestTj.admitted?.let { "$it 人" } ?: "未公布",
                    if (latestTj.admitted == 0) "当年未招调剂" else latestShare?.let { "占统考录取 $it" } ?: "占比未公布",
                    Modifier.weight(1f), true,
                )
                StatTile(
                    "累计调剂人数",
                    "$totalTransfer 人",
                    "覆盖 $knownTransferYears 个统计年份",
                    Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(
                    "最新调剂均分",
                    fmtOne(latestTj.scores?.mean),
                    latestTj.scores?.let { "中位 ${it.median.pretty()} · 样本 ${it.count} 人" } ?: "该年未收录分数名单",
                    Modifier.weight(1f),
                )
                StatTile(
                    "调剂 vs 一志愿中位",
                    diffValue,
                    diffYear?.let { "${it.first} 年同届对比" } ?: "暂无可比年份",
                    Modifier.weight(1f),
                    accent = diffYear != null && diffYear.third > diffYear.second,
                )
            }
        }

        TransferSourceCard(lib, p, transferMap)

        val planRows = years.map { y ->
            val t = transferMap[y]?.admitted
            val f = firstCount(y)
            PlanBarYear(y, f, t, (f ?: 0) + (t ?: 0))
        }.filter { it.barTotal > 0 }
        if (planRows.isNotEmpty()) {
            CardShell(
                "历年调剂名额与录取构成",
                "bar-chart-outline",
                "蓝色为一志愿统考录取，绿色为调剂录取；柱顶为两者合计（不含推免）。",
            ) {
                StackedPlanChart(planRows, firstLabel = "一志愿录取", secondLabel = "调剂录取", thirdLabel = null)
                Spacer(Modifier.height(4.dp))
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("年份", Modifier.weight(1f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = colors.onSurfaceVariant)
                        Text("一志愿", Modifier.weight(1f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Right), color = colors.onSurfaceVariant)
                        Text("调剂", Modifier.weight(1f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Right), color = colors.primary)
                        Text("调剂占比", Modifier.weight(1.1f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Right), color = colors.onSurfaceVariant)
                    }
                    years.forEach { y ->
                        val tj = transferMap[y]
                        val t = tj?.admitted
                        val f = firstCount(y)
                        val tot = if (f != null && t != null) f + t else null
                        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .35f)))
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("$y 年", Modifier.weight(1f), style = styles.bodyLarge.copy(fontWeight = FontWeight.Bold), color = colors.onSurface, maxLines = 1)
                            Text(f?.toString() ?: "—", Modifier.weight(1f), style = styles.bodyLarge.copy(textAlign = TextAlign.Right), color = colors.onSurface, maxLines = 1)
                            Text(
                                if (t == 0) "0（未招）" else t?.toString() ?: "—",
                                Modifier.weight(1f),
                                style = styles.bodyLarge.copy(fontWeight = FontWeight.Bold, textAlign = TextAlign.Right),
                                color = if (t != null && t > 0) TransferGreen else colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Text(percentText(t, tot) ?: "—", Modifier.weight(1.1f), style = styles.bodyLarge.copy(textAlign = TextAlign.Right), color = colors.onSurface, maxLines = 1)
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .35f)))
                }
            }
        }

        val boxRows = years.mapNotNull { y -> transferMap[y]?.scores?.let { y to it } }.sortedByDescending { it.first }
        if (boxRows.isNotEmpty()) {
            CardShell(
                "调剂拟录取分数分布",
                "analytics-outline",
                "箱体为调剂录取者初试分的中间 50%，橙色菱形为均分；仅统计公示名单中的普通计划样本。",
            ) {
                BoxPlotChart(boxRows.map { (y, s) -> BoxDatum(y, s.min.toDouble(), s.q1, s.median, s.q3, s.max.toDouble(), s.mean, s.count) })
                Spacer(Modifier.height(4.dp))
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
                        Text("年份 / 样本", Modifier.weight(1.5f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = colors.onSurfaceVariant)
                        Text("中位数", Modifier.weight(1f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Right), color = colors.onSurfaceVariant)
                        Text("均分", Modifier.weight(1f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Right), color = colors.onSurfaceVariant)
                        Text("最低–最高", Modifier.weight(1.4f), style = styles.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Right), color = colors.onSurfaceVariant)
                    }
                    boxRows.forEach { (y, s) ->
                        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .35f)))
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1.5f)) {
                                Text("$y 年调剂", style = styles.bodyLarge.copy(fontWeight = FontWeight.Bold), color = colors.onSurface, maxLines = 1)
                                Text("名单样本 ${s.count} 人", style = styles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                            }
                            Text(s.median.pretty(), Modifier.weight(1f), style = styles.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Right), color = colors.primary, maxLines = 1)
                            Text(fmtOne(s.mean), Modifier.weight(1f), style = styles.bodyLarge.copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Right), color = colors.onSurface, maxLines = 1)
                            Text("${s.min}–${s.max}", Modifier.weight(1.4f), style = styles.bodyLarge.copy(textAlign = TextAlign.Right), color = colors.onSurface, maxLines = 1)
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .35f)))
                }
            }
        }

        if (compareRows.size >= 1) {
            CardShell(
                "同届一志愿与调剂分数对比",
                "swap-horizontal-outline",
                "同一年同时有一志愿与调剂分数名单时，对比两者的中位分（均剔除专项计划）。",
            ) {
                compareRows.forEach { (y, fcMed, tjMed) ->
                    val d = tjMed - fcMed
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1.1f)) {
                            Text("$y 年", style = styles.bodyLarge.copy(fontWeight = FontWeight.Bold))
                            Text("一志愿 ${fcMed.pretty()} / 调剂 ${tjMed.pretty()}", style = styles.bodySmall, color = colors.onSurfaceVariant)
                        }
                        val badgeColor = when {
                            d > 0.05 -> TransferAmber
                            d < -0.05 -> TransferGreen
                            else -> colors.onSurfaceVariant
                        }
                        val badgeText = when {
                            d > 0.05 -> "调剂高 ${d.pretty()} 分"
                            d < -0.05 -> "调剂低 ${(-d).pretty()} 分"
                            else -> "中位分持平"
                        }
                        Box(
                            Modifier.clip(RoundedCornerShape(10.dp)).background(badgeColor.copy(alpha = .12f))
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(badgeText, style = styles.subhead.copy(fontWeight = FontWeight.Bold), color = badgeColor, maxLines = 1)
                        }
                    }
                }
            }
        }

        CardShell("历年调剂口径与来源", "document-text-outline", "人数统一采用学校年度统计报表最终录取数；分数分布来自调剂待录取公示名单。") {
            years.forEach { y ->
                val tj = transferMap[y]
                if (tj != null) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("$y 年", style = styles.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                tj.admitted?.let { "调剂录取 $it 人" } ?: "调剂人数未公布",
                                style = styles.subhead.copy(fontWeight = FontWeight.Medium),
                                color = if (tj.admitted != null && tj.admitted > 0) TransferGreen else colors.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(Uri.parse(tj.url).host ?: "来源见链接", style = styles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                        }
                        tj.rule?.let { Text(it, style = styles.bodyLarge.copy(fontSize = 14.sp, lineHeight = 21.sp), color = colors.onSurfaceVariant) }
                    }
                }
            }
        }
    }
}
