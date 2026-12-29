package cn.beacon

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.toPersistentList
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.theme.MochiTheme

@Composable
private fun filterColors(active: Boolean) = MochiDropdownDefaults.dropdownColors(
    buttonColor = MochiTheme.colorScheme.surfaceContainerLowest,
    buttonContentColor = if (active) MochiTheme.colorScheme.primary else MochiTheme.colorScheme.onSurface
)

@Composable
private fun RowScope.PickerText(label: String, expanded: Boolean, active: Boolean) {
    val tint = if (active || expanded) MochiTheme.colorScheme.primary else MochiTheme.colorScheme.onSurface
    Text(label, Modifier.weight(1f, fill = false), color = tint, style = MochiTheme.textStyles.subhead,
        maxLines = 1, overflow = TextOverflow.Ellipsis, minFontScale = .88f)
    Spacer(Modifier.width(3.dp))
    MochiIonicon(if (expanded) "chevron-up-outline" else "chevron-down-outline", tint = tint, size = 13.dp)
}

@Composable
internal fun ListFilter(label: String, options: List<String>, value: String, modifier: Modifier, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val items = remember(label, options) {
        (listOf("全部$label") + options).map { MochiItem(it) }.toPersistentList()
    }
    MochiDropdown(expanded, { expanded = it }, items, {
        select(if (it == 0) "" else options[it - 1])
        expanded = false
    }, modifier = modifier, selectedIndex = options.indexOf(value) + 1, menuWidth = 178.dp,
        buttonPadding = PaddingValues(horizontal = 3.dp), buttonMinHeight = 42.dp,
        colors = filterColors(value.isNotBlank()), behavior = MochiDropdownDefaults.behavior(liquidCover = false)) {
        PickerText(value.ifBlank { label }, expanded, value.isNotBlank())
    }
}

internal data class PickOption(val id: String, val title: String, val note: String = "", val keywords: String = "")

@Composable
internal fun SearchPicker(label: String, options: List<PickOption>, selected: String,
                          modifier: Modifier, hint: String = "搜索学校或简称", searchable: Boolean = true, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val filtered = remember(options, text) {
        if (text.isBlank()) options else options.filter {
            "${it.title} ${it.note} ${it.keywords}".contains(text.trim(), true)
        }
    }
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val active = selected.isNotBlank()
    MochiPopoverButton(expanded, {
        if (it) text = ""
        expanded = it
    }, popover = {
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            if (searchable) {
                Box(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    MochiSearchBar(text, { text = it }, placeholder = hint)
                }
            }
            if (filtered.isEmpty()) Text("没有匹配的结果", Modifier.padding(16.dp),
                color = colors.onSurfaceVariant, style = styles.subhead)
            else key(text) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 286.dp)) {
                    items(filtered, key = { it.id }) { option ->
                        val checked = option.id == selected
                        Row(Modifier.fillMaxWidth().heightIn(min = 47.dp)
                            .clickable { expanded = false; select(option.id) }
                            .padding(horizontal = 15.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(option.title, style = styles.subhead,
                                    color = if (checked) colors.primary else colors.onSurface)
                                if (option.note.isNotEmpty()) Text(option.note, style = styles.footnote, color = colors.onSurfaceVariant)
                            }
                            if (checked) MochiIonicon("checkmark-outline", tint = colors.primary, size = 18.dp)
                        }
                    }
                }
            }
        }
    }, modifier = modifier, width = 320.dp, contentPadding = PaddingValues(0.dp),
        buttonPadding = PaddingValues(horizontal = 4.dp), buttonMinHeight = 42.dp,
        colors = filterColors(active), behavior = MochiDropdownDefaults.behavior(liquidCover = false)) {
        PickerText(label, expanded, active)
    }
}

@Composable
internal fun PickerBar(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp))
        .background(MochiTheme.colorScheme.surfaceContainerLowest),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

internal fun schoolOptions(names: List<String>, all: Boolean) = buildList {
    if (all) add(PickOption("", "全部学校"))
    names.distinct().forEach { add(PickOption(it, it, keywords = aliases[it].orEmpty())) }
}

@Composable
internal fun ProjectPicker(programs: List<Program>, current: Program, choose: (String) -> Unit) {
    val schools = programs.groupBy { it.school }
    val local = schools.getValue(current.school)
    val options = schools.map { (school, projects) ->
        PickOption(school, school, "${projects.distinctBy { it.dept }.size} 个院系  ·  ${projects.size} 个项目",
            aliases[school].orEmpty())
    }
    val optionsByDept = local.map {
        PickOption(it.id, it.college, "${it.year} 年  ·  ${it.mode}  ·  ${it.dept}", it.name)
    }
    PickerBar {
        SearchPicker(current.school, options, current.school, Modifier.weight(1f)) { school ->
            val choices = schools.getValue(school)
            val next = choices.firstOrNull { it.id == current.id }
                ?: choices.firstOrNull { it.year == current.year && it.mode == current.mode }
                ?: choices.first()
            choose(next.id)
        }
        Spacer(Modifier.width(1.dp).height(18.dp).background(MochiTheme.colorScheme.outlineVariant))
        val short = current.college.removePrefix("柔性电子全国重点实验室/").substringBefore('/')
        SearchPicker("$short · ${current.mode}", optionsByDept, current.id,
            Modifier.weight(1.22f), "搜索院系、年份或学习方式", local.size > 4, choose)
    }
}
