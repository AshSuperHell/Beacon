package cn.beacon

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.*
import ui.feice.mochi.effect.content.MochiBlurCrossfade
import kotlinx.collections.immutable.persistentListOf

@Composable
fun Browse(lib: Library, wide: Boolean, favorites: Boolean, show: (Program) -> Unit, browse: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("全部") }
    var school by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val results = remember(lib.programs, if (favorites) lib.saved else null, query, filter, school, mode) {
        val words = query.trim().split(Regex("\\s+"))
        lib.programs.filter { (!favorites || it.id in lib.saved) && (school.isEmpty() || it.school == school) &&
            (mode.isEmpty() || mode == it.mode) && it.matches(words, filter) }
    }
    val current = results.find { it.id == selected } ?: results.firstOrNull()
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    LaunchedEffect(query, filter, school, mode) {
        if (list.firstVisibleItemIndex > 0) list.scrollToItem(0)
    }
    Row(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground())) {
        MochiLazyCompactTitleScaffold(
            title = if (favorites) "我的收藏" else "Beacon",
            modifier = if (wide) Modifier.fillMaxWidth(.38f).widthIn(min = 320.dp) else Modifier.fillMaxWidth(),
            listState = list, contentSpacing = 12.dp,
            searchBar = { MochiSearchBar(query, { query = it }, placeholder = "学校、专业、科目或代码") }
        ) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    MochiChip("全部院校", school.isEmpty(), { school = "" })
                    aliases.forEach { (name, alias) ->
                        MochiChip(alias, school == name, { school = if (school == name) "" else name })
                    }
                }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf("学硕", "专硕", "408").forEach { option ->
                        MochiChip(option, filter == option, { filter = if (filter == option) "全部" else option })
                    }
                    listOf("全日制", "非全日制").forEach { option ->
                        MochiChip(option, mode == option, { mode = if (mode == option) "" else option })
                    }
                }
            }
            if (results.isEmpty()) {
                item {
                    val empty = favorites && lib.saved.isEmpty()
                    val message = when {
                        lib.loading -> "正在读取本机资料"
                        lib.error -> "资料读取失败"
                        empty -> "还没有收藏"
                        else -> "没有符合条件的项目"
                    }
                    MochiEmptyState(message, action = {
                        if (empty) MochiButton(browse) { Text("查找专业") }
                        else if (query.isNotEmpty() || filter != "全部" || school.isNotEmpty() || mode.isNotEmpty()) MochiButton({
                            query = ""
                            school = ""
                            mode = ""
                            filter = "全部"
                        }) { Text("清除筛选") }
                    })
                }
            } else {
                if (!wide) item { ResultSummary(results) }
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${results.size} 个项目", style = styles.titleMedium.copy(fontWeight = FontWeight.Bold))
                        Spacer(Modifier.weight(1f))
                        Text("计划人数", color = colors.onSurfaceVariant, style = styles.footnote)
                    }
                }
                mochiListSection("results") {
                    rows(results, key = { it.id }) { p ->
                        val active = wide && current?.id == p.id
                        val compared = p.id in lib.compared
                        MochiListRow(
                            title = p.name,
                            colors = MochiListDefaults.colors(content = if (active) colors.primary else colors.onSurface),
                            titleTrailing = if (active) ({ MochiIonicon("caret-forward", style = MochiIconStyle.Filled, tint = colors.primary, size = 14.dp) }) else null,
                            subtitle = "${p.school}  ${p.code}  ${p.mode}\n${p.college}",
                            onClick = {
                                selected = p.id
                                if (!wide) show(p)
                            },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("${p.plan}", color = colors.primary, style = styles.titleMedium.copy(fontWeight = FontWeight.Bold))
                                        Text(p.planScope, color = colors.onSurfaceVariant, style = styles.footnote)
                                    }
                                    MochiIconButton({ lib.toggle(p, false) }, size = 44.dp, style = MochiButtonStyle.Text) {
                                        MochiIonicon(if (compared) "checkmark-circle" else "add-circle-outline",
                                            tint = if (compared) colors.primary else colors.onSurfaceVariant,
                                            contentDescription = if (compared) "移出对比" else "加入对比")
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
        if (wide) {
            Spacer(Modifier.fillMaxHeight().width(1.dp).background(colors.outlineVariant.copy(alpha = .4f)))
            if (current != null) MochiBlurCrossfade(current, Modifier.fillMaxSize()) { program ->
                key(program.id) { Detail(lib, program, back = false) }
            }
            else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                MochiIonicon("school-outline", size = 64.dp, tint = colors.outlineVariant)
            }
        }
    }
}

@Composable
fun Detail(lib: Library, p: Program, back: Boolean) {
    val saved = p.id in lib.saved
    val compared = p.id in lib.compared
    var trackIndex by rememberSaveable(p.id) { mutableIntStateOf(0) }
    var section by rememberSaveable(p.id) { mutableIntStateOf(0) }
    val detailList = rememberLazyListState()
    LaunchedEffect(section) {
        if (detailList.firstVisibleItemIndex > 0) detailList.scrollToItem(0)
    }
    var year by rememberSaveable(p.id) { mutableIntStateOf(p.admissions.firstOrNull()?.year ?: (p.year - 1)) }
    var scope by rememberSaveable(p.id) { mutableStateOf("普通计划") }
    val track = p.tracks.getOrElse(trackIndex) { p.tracks.first() }
    val cohort = remember(lib.programs, p) {
        lib.programs.filter { it.year == p.year && it.school == p.school && it.mode == p.mode && it.dept == p.dept }
    }
    MochiLazyCompactTitleScaffold(
        title = if (back) "专业详情" else p.school,
        listState = detailList,
        navigationIcon = if (back) ({ MochiBackButton() }) else null,
        actions = {
            MochiBarGroup(navId = "actions") {
                MochiBarGroupItem({ lib.toggle(p, true) }, navId = "favorite", contentKey = saved) {
                    MochiIonicon("bookmark", style = if (saved) MochiIconStyle.Filled else MochiIconStyle.Outline,
                        contentDescription = if (saved) "取消收藏" else "收藏")
                }
                MochiBarGroupItem({ lib.toggle(p, false) }, navId = "compare", contentKey = compared) {
                    MochiIonicon(if (compared) "checkmark-circle" else "add-circle-outline", contentDescription = if (compared) "移出对比" else "加入对比")
                }
            }
        },
        contentSpacing = 16.dp
    ) {
        item("sections") {
            MochiSegmentedControl(section, { section = it }, persistentListOf("招生概览", "录取分析", "考试科目"), Modifier.fillMaxWidth())
        }
        if (section == 0) item("overview") {
            Overview(p, if (p.sharedPlan) 0 else cohort.sumOf { it.plan }) { lib.open(p.planUrl) }
        }
        if (section != 0) item("identity") {
            MochiListCard {
                MochiListRow(p.name, subtitle = "${p.school}  ${p.mode}\n${p.college}", value = p.code)
            }
        }
        if (section == 1) {
            analysis(p, lib, year, { year = it }, scope, { scope = it })
            return@MochiLazyCompactTitleScaffold
        }
        if (section == 0) item("charts") {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 690.dp && p.lines.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(Modifier.weight(1.35f)) { Trend(p, lib::open) }
                        Box(Modifier.weight(1f)) { Distribution(p, cohort, lib::open) }
                    }
                } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (p.lines.isNotEmpty()) Trend(p, lib::open)
                    Distribution(p, cohort, lib::open)
                }
            }
        }
        if (saved) item("note") {
            var note by rememberSaveable(p.id) { mutableStateOf(lib.note(p.id)) }
            MochiTextField(note, {
                note = it
                lib.writeNote(p.id, it)
            }, Modifier.fillMaxWidth(), placeholder = "添加择校备注", singleLine = false, maxLength = 500)
        }
        if (section == 2) item("exam") {
            MochiListSection(header = "初试科目", footer = track.note.ifBlank { null }) {
                MochiListRow("研究方向", subtitle = track.name)
                track.papers.forEach { paper ->
                    MochiListRow(paper.drop(3).ifEmpty { paper }, value = paper.take(3), onClick = { lib.open(p.catalogUrl) })
                }
            }
        }
        if (section == 2 && p.tracks.size > 1) mochiListSection("tracks", "切换研究方向") {
            rows(p.tracks.size) { i ->
                val option = p.tracks[i]
                TrackRow(option, option == track) { trackIndex = i }
            }
        }
        item {
            MochiListSection(header = "官方资料", footer = "复试线仅代表进入复试的门槛，最终录取还取决于复试成绩与招生计划。") {
                MochiListRow("${p.year} 年招生专业目录", subtitle = "${p.school}  ${p.dept}  ${p.code}", chevron = true, onClick = { lib.open(p.catalogUrl) })
                MochiListRow("${p.year} 年${p.planLabel}", value = "${p.plan} 人", chevron = true, onClick = { lib.open(p.planUrl) })
                if (p.lines.isEmpty()) MochiListRow("历年复试线", value = "未收录")
                MochiListRow("录取分数与复试规则", chevron = true, onClick = { section = 1 })
            }
        }
    }
}

@Composable
private fun TrackRow(option: Track, checked: Boolean, select: () -> Unit) {
    MochiListRow(option.codes, subtitle = option.name, checked = checked, onClick = select)
}
