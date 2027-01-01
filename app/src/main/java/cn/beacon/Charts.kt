package cn.beacon

import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ui.feice.mochi.basic.Text
import ui.feice.mochi.theme.MochiTheme
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

val Ocean = Color(0xFF112F59)
val Seafoam = Color(0xFF60E4CE)
val Mist = Color(0xFFBDD4F7)
private val WarnAmber = Color(0xFFE59A3A)
private val ShareGreen = Color(0xFF46B393)

@Composable
fun ChartTitle(title: String, icon: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ui.feice.mochi.icons.MochiIonicon(icon, tint = MochiTheme.colorScheme.primary, size = 24.dp)
        Text(title, style = MochiTheme.textStyles.titleMedium.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold))
    }
}

private fun DrawScope.label(
    text: String, x: Float, y: Float, color: Color, sp: Float = 12f,
    align: Paint.Align = Paint.Align.CENTER, bold: Boolean = false,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp * density
        this.color = color.toArgb()
        textAlign = align
        isFakeBoldText = bold
    }
    drawContext.canvas.nativeCanvas.drawText(text, x, y, paint)
}

private fun fmtAxis(v: Double): String =
    if (kotlin.math.abs(v - v.roundToInt()) < 0.05) v.roundToInt().toString() else "%.1f".format(v)

private fun niceStep(rough: Double): Double {
    val r = rough.coerceAtLeast(0.1)
    val mag = 10.0.pow(floor(log10(r)))
    val norm = r / mag
    val mult = when {
        norm < 1.5 -> 1.0
        norm < 2.5 -> 2.0
        norm < 3.5 -> 2.5
        norm < 7.5 -> 5.0
        else -> 10.0
    }
    return mult * mag
}

private fun axisTicks(minV: Double, maxV: Double, divisions: Int = 4): List<Double> {
    val step = niceStep((maxV - minV).coerceAtLeast(1.0) / divisions)
    val lo = ceil(minV / step) * step
    val hi = floor(maxV / step) * step
    val out = mutableListOf<Double>()
    var v = lo
    while (v <= hi + step * 0.01 && out.size < 12) {
        out.add(if (step >= 1.0) v.roundToInt().toDouble() else v)
        v += step
    }
    return out
}

@Composable
private fun ChartLegend(items: List<Pair<String, Color>>) {
    val colors = MochiTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { (name, c) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(width = 14.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(c))
                Text(name, style = MochiTheme.textStyles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

data class LineSeries(
    val label: String,
    val points: List<Pair<Int, Double>>,
    val color: Color,
    val dashed: Boolean = false,
)

@Composable
fun MultiLineChart(series: List<LineSeries>, modifier: Modifier = Modifier) {
    val active = series.filter { it.points.isNotEmpty() }
    if (active.isEmpty()) return
    val colors = MochiTheme.colorScheme
    val years = active.flatMap { it.points.map { p -> p.first } }.distinct().sorted()
    val values = active.flatMap { it.points.map { p -> p.second } }
    val rawMin = values.min()
    val rawMax = values.max()
    val pad = ((rawMax - rawMin) * 0.18).coerceAtLeast(3.0)
    val minV = rawMin - pad
    val maxV = rawMax + pad

    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        active.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(width = 18.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(s.color))
                Text(s.label, style = MochiTheme.textStyles.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
    Canvas(modifier.fillMaxWidth().height(268.dp)) {
        val left = 52.dp.toPx()
        val right = size.width - 24.dp.toPx()
        val top = 30.dp.toPx()
        val bottom = size.height - 44.dp.toPx()
        fun xOf(year: Int): Float =
            if (years.size <= 1) (left + right) / 2 else left + (right - left) * (year - years.first()).toFloat() / (years.last() - years.first())
        fun yOf(v: Double): Float = (bottom - (bottom - top) * ((v - minV) / (maxV - minV)).toFloat()).toFloat()

        axisTicks(minV, maxV, 4).forEach { v ->
            val y = yOf(v)
            drawLine(colors.outlineVariant.copy(alpha = .45f), Offset(left, y), Offset(right, y), 1.dp.toPx())
            label(fmtAxis(v), left - 10.dp.toPx(), y + 4.dp.toPx(), colors.onSurfaceVariant, 12f, Paint.Align.RIGHT)
        }
        years.forEach { yr ->
            label("$yr", xOf(yr), bottom + 26.dp.toPx(), colors.onSurfaceVariant, 12.5f)
        }
        active.forEach { s ->
            val pts = s.points.sortedBy { it.first }
            for (i in 0 until pts.size - 1) {
                val a = pts[i]
                val b = pts[i + 1]
                drawLine(
                    s.color, Offset(xOf(a.first), yOf(a.second)), Offset(xOf(b.first), yOf(b.second)),
                    strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round,
                    pathEffect = if (s.dashed) PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx())) else null,
                )
            }
            pts.forEach { (yr, v) ->
                val x = xOf(yr)
                val y = yOf(v)
                drawCircle(colors.surface, 6.5.dp.toPx(), Offset(x, y))
                drawCircle(s.color, 4.8.dp.toPx(), Offset(x, y))
                if (!s.dashed) {
                    label(fmtAxis(v), x, y - 12.dp.toPx(), s.color, 12.5f, bold = true)
                }
            }
        }
    }
}

data class PlanBarYear(val year: Int, val exam: Int?, val recommended: Int?, val total: Int?) {
    val barTotal: Int get() = total ?: ((exam ?: 0) + (recommended ?: 0))
}

@Composable
fun StackedPlanChart(
    rows: List<PlanBarYear>,
    firstLabel: String = "统考",
    secondLabel: String = "推免",
    thirdLabel: String? = "未拆分差额",
    modifier: Modifier = Modifier,
) {
    val data = rows.filter { it.barTotal > 0 }.sortedBy { it.year }
    if (data.isEmpty()) return
    val colors = MochiTheme.colorScheme
    val maxTotal = data.maxOf { it.barTotal }.coerceAtLeast(1)
    val step = niceStep(maxTotal / 3.0)
    val topTick = ceil(maxTotal / step) * step
    val axisMax = topTick + step * 0.28

    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        listOfNotNull(firstLabel to colors.primary, secondLabel to ShareGreen, thirdLabel?.let { it to colors.outlineVariant }).forEach { (name, c) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(c))
                Text(name, style = MochiTheme.textStyles.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
    Canvas(modifier.fillMaxWidth().height(256.dp)) {
        val left = 50.dp.toPx()
        val right = size.width - 16.dp.toPx()
        val top = 28.dp.toPx()
        val bottom = size.height - 38.dp.toPx()
        val maxH = bottom - top
        fun yOf(v: Double) = bottom - (maxH * (v / axisMax)).toFloat()
        var tv = 0.0
        while (tv <= topTick + step * 0.01) {
            val y = yOf(tv)
            drawLine(colors.outlineVariant.copy(alpha = .45f), Offset(left, y), Offset(right, y), 1.dp.toPx())
            label(fmtAxis(tv), left - 9.dp.toPx(), y + 4.dp.toPx(), colors.onSurfaceVariant, 12f, Paint.Align.RIGHT)
            tv += step
        }
        val slot = (right - left) / data.size
        val barW = (slot * 0.52f).coerceIn(36.dp.toPx(), 68.dp.toPx())
        data.forEachIndexed { idx, row ->
            val cx = left + slot * (idx + 0.5f)
            var yCursor = bottom
            val examH = if (row.exam != null) maxH * (row.exam.toFloat() / axisMax.toFloat()) else 0f
            val recH = if (row.recommended != null) maxH * (row.recommended.toFloat() / axisMax.toFloat()) else 0f
            val otherH = (maxH * (row.barTotal.toFloat() / axisMax.toFloat()) - examH - recH).coerceAtLeast(0f)
            if (examH > 0f) {
                yCursor -= examH
                drawRect(colors.primary, Offset(cx - barW / 2, yCursor), Size(barW, examH))
            }
            if (recH > 0f) {
                yCursor -= recH
                drawRect(ShareGreen, Offset(cx - barW / 2, yCursor), Size(barW, recH))
            }
            if (otherH > 0.5f) {
                yCursor -= otherH
                drawRect(colors.outlineVariant.copy(alpha = .8f), Offset(cx - barW / 2, yCursor), Size(barW, otherH))
            }
            label("${row.barTotal}", cx, yCursor - 9.dp.toPx(), colors.onSurface, 13f, bold = true)
            if (examH >= 24.dp.toPx() && row.exam != null) {
                label("${row.exam}", cx, bottom - examH / 2 + 4.dp.toPx(), Color.White, 12f, bold = true)
            }
            label("${row.year}", cx, bottom + 26.dp.toPx(), colors.onSurfaceVariant, 12.5f)
        }
    }
}

data class BoxDatum(
    val year: Int, val min: Double, val q1: Double, val median: Double, val q3: Double,
    val max: Double, val mean: Double?, val count: Int,
)

@Composable
fun BoxPlotChart(items: List<BoxDatum>, modifier: Modifier = Modifier) {
    val colors = MochiTheme.colorScheme
    val sorted = items.sortedBy { it.year }
    if (sorted.isEmpty()) return
    val rawMin = sorted.minOf { it.min }
    val rawMax = sorted.maxOf { it.max }
    val span = (rawMax - rawMin).coerceAtLeast(30.0)
    val minV = (rawMin - span * 0.17).coerceAtLeast(0.0)
    val maxV = rawMax + span * 0.17

    Canvas(modifier.fillMaxWidth().height(320.dp)) {
        val left = 54.dp.toPx()
        val right = size.width - 20.dp.toPx()
        val top = 32.dp.toPx()
        val bottom = size.height - 66.dp.toPx()
        fun yOf(v: Double) = (bottom - (bottom - top) * ((v - minV) / (maxV - minV)).toFloat()).toFloat()

        axisTicks(minV, maxV, 4).forEach { v ->
            val y = yOf(v)
            drawLine(colors.outlineVariant.copy(alpha = .5f), Offset(left, y), Offset(right, y), 1.dp.toPx())
            label(fmtAxis(v), left - 10.dp.toPx(), y + 4.5.dp.toPx(), colors.onSurfaceVariant, 12f, Paint.Align.RIGHT)
        }

        val slot = (right - left) / sorted.size
        val boxW = (slot * 0.42f).coerceIn(60.dp.toPx(), 108.dp.toPx())
        sorted.forEachIndexed { idx, d ->
            val cx = left + slot * (idx + 0.5f)
            val whiskerColor = colors.onSurfaceVariant.copy(alpha = .85f)
            drawLine(whiskerColor, Offset(cx, yOf(d.min)), Offset(cx, yOf(d.max)), 2.dp.toPx(), cap = StrokeCap.Round)
            val capW = boxW * .44f
            drawLine(whiskerColor, Offset(cx - capW, yOf(d.min)), Offset(cx + capW, yOf(d.min)), 2.4.dp.toPx(), cap = StrokeCap.Round)
            drawLine(whiskerColor, Offset(cx - capW, yOf(d.max)), Offset(cx + capW, yOf(d.max)), 2.4.dp.toPx(), cap = StrokeCap.Round)

            val qTop = yOf(d.q3)
            val boxH = (yOf(d.q1) - qTop).coerceAtLeast(4f)
            val cr = CornerRadius(9.dp.toPx(), 9.dp.toPx())
            drawRoundRect(
                colors.primary.copy(alpha = .18f), Offset(cx - boxW / 2, qTop),
                Size(boxW, boxH), cornerRadius = cr,
            )
            drawRoundRect(
                colors.primary.copy(alpha = .45f), Offset(cx - boxW / 2, qTop),
                Size(boxW, boxH), cornerRadius = cr, style = Stroke(1.4.dp.toPx()),
            )
            drawLine(
                colors.primary, Offset(cx - boxW / 2 + 3.dp.toPx(), yOf(d.median)),
                Offset(cx + boxW / 2 - 3.dp.toPx(), yOf(d.median)), 4.dp.toPx(), cap = StrokeCap.Round,
            )
            d.mean?.let { m ->
                val my = yOf(m)
                val r = 6.5.dp.toPx()
                val path = Path().apply {
                    moveTo(cx, my - r); lineTo(cx + r, my); lineTo(cx, my + r); lineTo(cx - r, my); close()
                }
                drawPath(path, WarnAmber)
                drawPath(path, colors.surface, style = Stroke(1.4.dp.toPx()))
            }
            label("${d.max.toInt()}", cx, yOf(d.max) - 10.dp.toPx(), colors.onSurface, 13f, bold = true)
            label("${d.min.toInt()}", cx, yOf(d.min) + 21.dp.toPx(), colors.onSurfaceVariant, 12.5f)
            label("中位 ${d.median.pretty()}", cx, bottom + 27.dp.toPx(), colors.primary, 13f, bold = true)
            label("${d.year} 年 · ${d.count}人", cx, bottom + 50.dp.toPx(), colors.onSurfaceVariant, 12.5f)
        }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.size(15.dp).clip(RoundedCornerShape(4.dp)).background(colors.primary.copy(alpha = .2f)).border(1.dp, colors.primary.copy(alpha = .5f), RoundedCornerShape(4.dp)))
            Text("箱体 Q1–Q3", style = MochiTheme.textStyles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.size(width = 18.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(colors.primary))
            Text("中位数", style = MochiTheme.textStyles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Canvas(Modifier.size(13.dp)) {
                val r = size.width / 2
                drawPath(Path().apply { moveTo(r, 0f); lineTo(size.width, r); lineTo(r, size.height); lineTo(0f, r); close() }, WarnAmber)
            }
            Text("均分", style = MochiTheme.textStyles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
        }
        Text("上下须：最低–最高分", style = MochiTheme.textStyles.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
fun BandRateChart(bands: List<Band>) {
    val colors = MochiTheme.colorScheme
    val valid = bands.filter { it.total != null && it.total > 0 }.sortedBy { it.start }
    if (valid.isEmpty()) return
    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
        val canvasWidth = maxOf(maxWidth, (valid.size * 86).dp)
        Canvas(Modifier.width(canvasWidth).height(252.dp)) {
            val left = 50.dp.toPx()
            val right = size.width - 14.dp.toPx()
            val top = 28.dp.toPx()
            val bottom = size.height - 60.dp.toPx()
            val h = bottom - top
            for (i in 0..2) {
                val y = bottom - h * i / 2
                drawLine(colors.outlineVariant.copy(alpha = .45f), Offset(left, y), Offset(right, y), 1.dp.toPx())
                label("${i * 50}%", left - 8.dp.toPx(), y + 4.dp.toPx(), colors.onSurfaceVariant, 12f, Paint.Align.RIGHT)
            }
            val slot = (right - left) / valid.size
            val bw = (slot * 0.6f).coerceIn(32.dp.toPx(), 60.dp.toPx())
            valid.forEachIndexed { i, b ->
                val rate = (b.selected.toFloat() / b.total!!.toFloat()).coerceIn(0f, 1f)
                val cx = left + slot * (i + 0.5f)
                val bh = h * rate
                drawRoundRect(
                    colors.primary, Offset(cx - bw / 2, bottom - bh), Size(bw, bh.coerceAtLeast(3f)),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )
                label("${(rate * 100).roundToInt()}%", cx, bottom - bh - 9.dp.toPx(), colors.primary, 12.5f, bold = true)
                label("${b.start}–${b.start + 9}", cx, bottom + 24.dp.toPx(), colors.onSurface, 12f)
                label("${b.selected}/${b.total}", cx, bottom + 44.dp.toPx(), colors.onSurfaceVariant, 11.5f)
            }
        }
    }
    Text("柱上百分比为该分数段录取率（录取/进面），底部为人数；分数段按 10 分一档划分。",
        style = MochiTheme.textStyles.bodySmall, color = colors.onSurfaceVariant)
}
