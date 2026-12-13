package cn.beacon

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.content.MochiCounterText
import ui.feice.mochi.effect.content.MochiBlurText
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.theme.MochiTheme
import kotlin.math.roundToInt

val Ocean = Color(0xFF112F59)
val Seafoam = Color(0xFF60E4CE)
val Mist = Color(0xFFBDD4F7)

@Composable
fun ResultSummary(results: List<Program>) {
    val styles = MochiTheme.textStyles
    val academic = results.count { it.degree == "学硕" }
    val professional = results.size - academic
    val departments = results.distinctBy { it.school to it.dept }.size
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Ocean).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("覆盖 ${departments} 个院系", color = Color.White,
            style = styles.titleMedium.copy(fontWeight = FontWeight.Bold))
        Row(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape),
            horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (academic > 0) Spacer(Modifier.weight(academic.toFloat()).fillMaxHeight().background(Seafoam))
            if (professional > 0) Spacer(Modifier.weight(professional.toFloat()).fillMaxHeight().background(Mist))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("学硕   $academic", color = Seafoam, style = styles.subhead)
            Text("专硕   $professional", color = Mist, style = styles.subhead)
        }
    }
}

@Composable
fun Overview(p: Program, total: Int, source: () -> Unit) {
    val styles = MochiTheme.textStyles
    val share = if (total == 0) 0f else p.plan.toFloat() / total
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(share) { sweep.animateTo(share, tween(620)) }
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Ocean).clickable(onClick = source)) {
        val compact = maxWidth < 410.dp
        Row(Modifier.fillMaxWidth().padding(if (compact) 18.dp else 24.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("${p.year}   /   ${p.code}   ${p.degree}   ${p.mode}", color = Mist, style = styles.footnote)
                Text(p.name, color = Color.White, style = styles.headlineMedium.copy(fontWeight = FontWeight.Bold))
                Text("${p.school}  ${p.college}", color = Mist, style = styles.subhead)
                Row(Modifier.padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${p.plan}", color = Seafoam, style = styles.headlineLarge.copy(fontWeight = FontWeight.Bold))
                    Text("  人  ${p.planLabel}", color = Color.White, style = styles.footnote)
                    MochiIonicon("arrow-up-outline", Modifier.padding(start = 4.dp).graphicsLayer { rotationZ = 45f }, tint = Mist, size = 16.dp)
                }
            }
            if (total > 0 && this@BoxWithConstraints.maxWidth > 284.dp) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(if (compact) 82.dp else 108.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                        val stroke = Stroke(9.dp.toPx(), cap = StrokeCap.Round)
                        drawCircle(Mist.copy(alpha = .17f), style = stroke)
                        drawArc(Seafoam, -90f, 360f * sweep.value, false, style = stroke)
                    }
                    Text("${(share*100).roundToInt()}%", color = Color.White, style = styles.titleLarge.copy(fontWeight = FontWeight.Bold))
                }
                Text("院内计划占比", Modifier.padding(top = 7.dp), Mist, styles.footnote)
            }
        }
    }
}

@Composable
fun ChartTitle(title: String, icon: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        MochiIonicon(icon, tint = MochiTheme.colorScheme.primary, size = 21.dp)
        Text(title, style = MochiTheme.textStyles.titleMedium.copy(fontWeight = FontWeight.Bold))
    }
}

@Composable
fun Trend(p: Program, source: (String) -> Unit) {
    val styles = MochiTheme.textStyles
    val colors = MochiTheme.colorScheme
    val years = (p.lines.first().year..p.lines.last().year).toList()
    var picked by rememberSaveable(p.id) { mutableIntStateOf(years.last()) }
    val line = p.lines.find { it.year == picked } ?: p.lines.last()
    val previous = p.lines.find { it.year == line.year - 1 }
    val low = p.lines.minOf { it.total } - 5
    val high = p.lines.maxOf { it.total } + 5
    val ink = colors.primary
    MochiListCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ChartTitle(if (line.label == "专业线") "专业复试线" else "复试基本线", "analytics-outline")
            Row(verticalAlignment = Alignment.CenterVertically) {
                MochiBlurText("${line.year} 年${line.label}   ", color = colors.onSurfaceVariant, style = styles.subhead)
                MochiCounterText(line.total.toLong(), color = ink, style = styles.headlineSmall.copy(fontWeight = FontWeight.Bold))
                Text(" 分", color = ink, style = styles.subhead)
                if (previous != null) {
                    val diff = line.total - previous.total
                    Spacer(Modifier.weight(1f))
                    Text(if (diff == 0) "同比持平" else "同比 ${if (diff > 0) "+" else ""}$diff",
                        color = colors.onSurfaceVariant, style = styles.footnote)
                }
            }
            if (years.size > 1) BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = maxOf(maxWidth, (years.size * 48).dp)
                Box(Modifier.horizontalScroll(rememberScrollState()).width(width)) {
                    Canvas(Modifier.fillMaxWidth().height(112.dp).padding(top = 20.dp)) {
                        val step = size.width / years.size
                        fun point(item: Line) = Offset(step * (item.year - years.first() + .5f),
                            size.height * (high - item.total) / (high - low))
                        repeat(3) {
                            val y = it * size.height / 2
                            drawLine(colors.outlineVariant.copy(alpha = .45f), Offset(0f, y), Offset(size.width, y),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 8f)))
                        }
                        for ((a,b) in p.lines.zipWithNext()) {
                            if (b.year != a.year + 1) continue
                            val left = point(a)
                            val right = point(b)
                            val area = Path().apply {
                                moveTo(left.x, size.height)
                                lineTo(left.x, left.y)
                                lineTo(right.x, right.y)
                                lineTo(right.x, size.height)
                                close()
                            }
                            drawPath(area, Brush.verticalGradient(listOf(ink.copy(alpha = .23f), ink.copy(alpha = .015f))))
                            drawLine(ink, left, right, 3.dp.toPx(), StrokeCap.Round)
                        }
                        p.lines.forEach {
                            val xy = point(it)
                            if (it == line) drawCircle(ink.copy(alpha = .18f), 10.dp.toPx(), xy)
                            drawCircle(ink, 5.dp.toPx(), xy)
                            drawCircle(colors.surfaceContainerLowest, 2.5.dp.toPx(), xy)
                        }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        years.forEach { year ->
                            val item = p.lines.find { it.year == year }
                            val active = line == item
                            Box(Modifier.weight(1f).height(150.dp).clickable(enabled = item != null) { picked = year },
                                contentAlignment = Alignment.TopCenter) {
                                if (item != null) Text("${item.total}",
                                    Modifier.offset(y = (92f * (high - item.total) / (high - low) - 2).dp),
                                    color = if (active) ink else colors.onSurfaceVariant, style = styles.labelMedium)
                                Text("$year", Modifier.align(Alignment.BottomCenter).clip(CircleShape)
                                    .background(if (active) colors.primaryContainer else Color.Transparent)
                                    .padding(horizontal = 6.dp, vertical = 5.dp),
                                    color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                    style = styles.footnote)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().clickable { source(line.url) }.heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("单科线   ${line.papers}", Modifier.weight(1f), colors.onSurfaceVariant, styles.footnote)
                Text("原文", color = ink, style = styles.footnote)
                MochiIonicon("open-outline", Modifier.padding(start = 5.dp), tint = ink, size = 15.dp)
            }
        }
    }
}

@Composable
fun Bar(label: String, number: Int, maximum: Int, color: Color, click: () -> Unit) {
    val styles = MochiTheme.textStyles
    Column(Modifier.fillMaxWidth().clickable(onClick = click).padding(vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = styles.subhead)
            Text("  $number 人", color = color, style = styles.titleSmall.copy(fontWeight = FontWeight.Bold))
        }
        Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(8.dp).clip(CircleShape)
            .background(MochiTheme.colorScheme.outlineVariant.copy(alpha = .32f))) {
            Spacer(Modifier.fillMaxWidth(number.toFloat()/maximum.coerceAtLeast(1)).fillMaxHeight().clip(CircleShape).background(color))
        }
    }
}

@Composable
fun Distribution(p: Program, cohort: List<Program>, source: (String) -> Unit) {
    val colors = MochiTheme.colorScheme
    if (p.sharedPlan) {
        MochiListCard {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ChartTitle("院系招生范围", "school-outline")
                Text("${p.mode}共拟招 ${p.plan} 人，含推免。该名额由本院系 ${cohort.size} 个专业共享，专业名额未单列。",
                    style = MochiTheme.textStyles.subhead)
                Text(cohort.joinToString(" · ") { it.name }, style = MochiTheme.textStyles.footnote, color = colors.onSurfaceVariant)
            }
        }
        return
    }
    val peers = cohort.take(4).let { if (p in it) it else it.take(3) + p }
    MochiListCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
            ChartTitle("院内${p.planLabel}", "bar-chart-outline")
            Text("${p.year} 年${p.mode}合计 ${cohort.sumOf { it.plan }} 人", Modifier.padding(vertical = 10.dp),
                colors.onSurfaceVariant, MochiTheme.textStyles.footnote)
            peers.forEach {
                Bar(it.name, it.plan, cohort.first().plan,
                    if (it == p) colors.primary else colors.secondary) { source(it.planUrl) }
            }
            if (peers.size < cohort.size) Text("显示计划数靠前的专业及当前专业", color = colors.onSurfaceVariant,
                style = MochiTheme.textStyles.footnote)
        }
    }
}
