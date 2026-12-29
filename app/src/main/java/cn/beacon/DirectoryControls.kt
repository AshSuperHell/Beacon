package cn.beacon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.theme.MochiTheme

@Composable
internal fun FilterPanel(
    modifier: Modifier = Modifier,
    count: Int,
    onClose: () -> Unit,
    reset: () -> Unit,
    body: @Composable () -> Unit,
) {
    SidePanelFrame(
        title = "筛选",
        onClose = onClose,
        closeNavId = "filterClose",
        modifier = modifier,
        actions = { MochiBarButton("重置", reset, navId = "resetFilters") },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            body()
            MochiButton({ onClose() }, Modifier.fillMaxWidth(), style = MochiButtonStyle.ProminentGlass) {
                Text("查看 $count 条结果")
            }
        }
    }
}

@Composable
internal fun ChoiceGroup(title: String, choices: List<String>, current: String, choose: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(title, style = MochiTheme.textStyles.subhead, color = MochiTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            choices.forEach { value ->
                MochiChip(value, current == value, { choose(if (current == value) "" else value) })
            }
        }
    }
}

@Composable
internal fun ProgramRow(p: Program, lib: Library, showSchool: Boolean, active: Boolean, open: () -> Unit) {
    val colors = MochiTheme.colorScheme
    val compared = p.id in lib.compared
    val department = p.college.removePrefix("柔性电子全国重点实验室/").substringBefore('/')
    val label = if (showSchool) "${aliases[p.school] ?: p.school} · $department" else department
    MochiListRow(
        title = p.name,
        colors = MochiListDefaults.colors(content = if (active) colors.primary else colors.onSurface),
        subtitle = "$label\n${p.code}  ·  ${p.degree}  ·  ${p.mode}",
        onClick = open,
        trailing = {
            MochiIconButton({ lib.toggle(p, false) }, size = 44.dp, style = MochiButtonStyle.Text) {
                MochiIonicon(if (compared) "checkmark-circle" else "add-circle-outline",
                    tint = if (compared) colors.primary else colors.onSurfaceVariant,
                    contentDescription = if (compared) "移出对比" else "加入对比")
            }
        }
    )
}
