package cn.beacon

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ui.feice.mochi.basic.*
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.theme.MochiTheme

@Composable
fun RiskPill(text: String, severe: Boolean) {
    val fg = if (severe) MochiTheme.colorScheme.error else Color(0xFFC2660E)
    Box(
        Modifier.clip(RoundedCornerShape(6.dp)).background(fg.copy(alpha = .11f))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(text, style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.Medium), color = fg)
    }
}

@Composable
fun MetricBar(
    label: String,
    valueLabel: String,
    fraction: Float,
    color: Color,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val styles = MochiTheme.textStyles
    val colors = MochiTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = styles.subhead, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            Text(valueLabel, style = styles.subhead.copy(fontWeight = FontWeight.SemiBold), color = color)
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(colors.outlineVariant.copy(alpha = .28f))) {
            Spacer(
                Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight()
                    .clip(CircleShape).background(color)
            )
        }
        if (subtitle != null) {
            Text(subtitle, style = styles.footnote, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
fun CardShell(title: String, icon: String, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val styles = MochiTheme.textStyles
    val colors = MochiTheme.colorScheme
    MochiListCard {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ChartTitle(title, icon)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = styles.subhead.copy(fontSize = 14.sp, lineHeight = 21.sp), color = colors.onSurfaceVariant)
            }
            content()
        }
    }
}

@Composable
fun KeyValueRow(label: String, value: String, strong: Boolean = false) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = styles.subhead.copy(fontSize = 16.sp), color = colors.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Text(
            value,
            style = if (strong) styles.titleMedium.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold) else styles.subhead.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium),
            color = if (strong) colors.primary else colors.onSurface,
        )
    }
}
