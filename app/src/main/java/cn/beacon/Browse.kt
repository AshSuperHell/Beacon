package cn.beacon

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.*
import kotlinx.collections.immutable.persistentListOf


private data class MajorResult(
    val key: String, val name: String, val code: String, val degree: String,
    val choices: List<Program>, val schools: Int
)

private fun groupMajors(programs: List<Program>, names: Map<String, String>): List<MajorResult> =
    programs.groupBy { it.majorId }.map { (key, choices) ->
        val first = choices.first()
        val name = names.getValue(key)
        MajorResult(key, name, first.code, first.degree, choices, choices.distinctBy { it.school }.size)
    }.sortedWith(compareByDescending<MajorResult> { it.schools }.thenByDescending { it.choices.size }.thenBy { it.code })

@Composable
fun Browse(lib: Library, wide: Boolean, favorites: Boolean, show: (Program) -> Unit,
           back: Boolean = false, browse: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var school by rememberSaveable { mutableStateOf("") }
    var degree by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf("") }
    var exam by rememberSaveable { mutableStateOf("") }
    var coverage by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf("") }
    var project by rememberSaveable { mutableStateOf("") }
    var mobileOpen by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val filter = ProgramFilter(query, degree, mode, school, exam.isNotEmpty())
    val clear = { school = ""; degree = ""; mode = ""; exam = ""; coverage = "" }
    val allById = remember(lib.programs) { lib.programs.associateBy { it.id } }
    val refs by remember(filter) { lib.db.gateway.search(filter) }.collectAsState(initial = emptyList())
    val saves = if (favorites) lib.saved else null
    val results = remember(refs, allById, saves, coverage) {
        refs.mapNotNull { allById[it.id] }.filter { p ->
            (saves == null || p.id in saves) && when (coverage) {
                "有分数段" -> p.admissions.any { it.bands.isNotEmpty() }
                "有录取分" -> p.admissions.any { it.low != null }
                "有报录统计" -> p.admissions.any { it.applicants != null }
                else -> true
            }
        }
    }
    val titles = remember(lib.programs) {
        lib.programs.groupBy { it.majorId }.mapValues { (_, offerings) ->
            val labels = offerings.map { it.name }.distinct()
            val base = labels.map { it.substringBefore('（').trim() }.distinct()
            if (labels.size > 1 && base.size == 1) base.first() else labels.minBy { it.length }
        }
    }
    val majors = remember(results, favorites, titles) { if (favorites) emptyList() else groupMajors(results, titles) }
    val major = majors.find { it.key == selected } ?: majors.firstOrNull()
    val projects = if (favorites) results else major?.choices.orEmpty()
    val current = projects.find { it.id == project } ?: projects.firstOrNull()
    val schools = remember(lib.programs, saves) {
        schoolOptions(lib.programs.filter { saves == null || it.id in saves }.map { it.school }.distinct().sorted(), true)
    }
    val extras = listOf(exam, coverage).filter { it.isNotEmpty() }
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    val detailOnly = !wide && !favorites && mobileOpen
    androidx.activity.compose.BackHandler(enabled = detailOnly) { mobileOpen = false }
    LaunchedEffect(filter, coverage) {
        if (list.firstVisibleItemIndex != 0 || list.firstVisibleItemScrollOffset != 0) list.scrollToItem(0)
    }
    Box(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground())) {
        if (!detailOnly) MochiLazyCompactTitleScaffold(
            title = if (favorites) "我的收藏" else "专业库",
            modifier = if (wide) Modifier.fillMaxWidth(.38f) else Modifier.fillMaxWidth(),
            listState = list, contentSpacing = 10.dp,
            navigationIcon = if (back) ({ MochiBackButton() }) else null,
            actions = {
                if (filter != ProgramFilter() || coverage.isNotEmpty()) {
                    MochiBarButton("重置", { query = ""; clear() }, navId = "resetMajor")
                }
            },
            searchBar = { MochiSearchBar(query, { query = it }, placeholder = "搜索专业名称、代码或考试科目") }
        ) {
            item("filters") {
                PickerBar {
                    ListFilter("学位类型", listOf("学硕", "专硕"), degree, Modifier.weight(1.18f)) { degree = it }
                    ListFilter("学习方式", listOf("全日制", "非全日制"), mode, Modifier.weight(1.18f)) { mode = it }
                    SearchPicker(aliases[school] ?: school.ifBlank { "学校" }, schools, school, Modifier.weight(1f)) { school = it }
                    Row(Modifier.weight(.82f).heightIn(min = 42.dp).clickable { filterOpen = true },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        val tint = if (extras.isEmpty()) colors.onSurface else colors.primary
                        Text(if (extras.isEmpty()) "更多" else "更多 ${extras.size}", color = tint, style = styles.subhead)
                        MochiIonicon("options-outline", size = 16.dp, tint = tint, modifier = Modifier.padding(start = 3.dp))
                    }
                }
            }
            if (extras.isNotEmpty()) item {
                Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    extras.forEach { value ->
                        MochiChip("$value  ×", true, { if (exam == value) exam = "" else coverage = "" })
                    }
                }
            }
            if (results.isEmpty()) item {
                val empty = favorites && lib.saved.isEmpty()
                MochiEmptyState(when {
                    lib.loading -> "正在读取专业"
                    lib.error -> "资料读取失败"
                    empty -> "还没有收藏"
                    else -> "没有符合条件的专业"
                }, action = {
                    if (empty) MochiButton(browse) { Text("查找专业") }
                    else if (!lib.loading) MochiButton({ query = ""; clear() }) { Text("清除筛选") }
                })
            } else if (favorites) {
                mochiListSection("saved", "已收藏  ·  ${results.size} 个项目") {
                    rows(results, key = { it.id }) { p ->
                        val active = wide && current?.id == p.id
                        val label = if (school.isEmpty()) "${aliases[p.school] ?: p.school} · " else ""
                        val department = p.college.removePrefix("柔性电子全国重点实验室/").substringBefore('/')
                        val risk = programRisks(p, lib.programs).firstOrNull()
                        val riskText = risk?.let { "  ·  ${it.text}" }.orEmpty()
                        MochiListRow(
                            title = p.name,
                            colors = MochiListDefaults.colors(content = if (active) colors.primary else colors.onSurface),
                            subtitle = "$label$department\n${p.code}  ·  ${p.degree}  ·  统考 ${p.plan?.let { "$it 人" } ?: "未单列"}$riskText",
                            chevron = !wide,
                            onClick = {
                                project = p.id
                                if (!wide) show(p)
                            },
                        )
                    }
                }
            } else {
                mochiListSection("majors", "${majors.size} 个专业   ·   ${results.distinctBy { it.school }.size} 所院校") {
                    rows(majors, key = { it.key }) { m ->
                        val active = wide && major?.key == m.key
                        val single = m.choices.first().school
                        val note = if (m.schools == 1 && school.isEmpty()) "   ·   ${aliases[single] ?: single}" else ""
                        val minPlan = m.choices.mapNotNull { it.plan }.minOrNull()
                        MochiListRow(m.name, subtitle = "${m.code}   ·   ${m.degree}$note   ·   统考 ${minPlan?.let { "${it} 人起" } ?: "未单列"}",
                            colors = MochiListDefaults.colors(content = if (active) colors.primary else colors.onSurface),
                            trailing = {
                                Text("${m.schools} 所", color = if (active) colors.primary else colors.onSurfaceVariant,
                                    style = styles.subhead)
                            }, chevron = !wide, onClick = {
                                if (major?.key != m.key) project = ""
                                selected = m.key
                                mobileOpen = !wide
                            })
                    }
                }
            }
        }
        if (wide) Spacer(Modifier.fillMaxHeight().width(1.dp).background(colors.outlineVariant.copy(alpha = .4f)))
        if (wide || detailOnly) {
            if (current != null) {
                key(major?.key ?: current.id) {
                    Detail(lib, current, back = detailOnly,
                        onReturn = { mobileOpen = false },
                        heading = major?.let { "${it.name} · ${it.schools} 所" },
                        switcher = if (favorites) null else ({
                            ProjectPicker(projects, current) { project = it }
                        }))
                }
            } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (detailOnly && !lib.loading) MochiButton({ mobileOpen = false }) { Text("返回专业库") }
                else MochiIonicon("school-outline", size = 64.dp, tint = colors.outlineVariant)
            }
        }
    }
    SidePanelOverlay(open = filterOpen, onClose = { filterOpen = false }) { panelModifier ->
        FilterPanel(
            modifier = panelModifier,
            count = if (favorites) results.size else majors.size,
            onClose = { filterOpen = false },
            reset = clear,
        ) {
            ChoiceGroup("初试科目", listOf("408 统考"), exam) { exam = it }
            ChoiceGroup("录取数据", listOf("有分数段", "有录取分", "有报录统计"), coverage) { coverage = it }
            Text("分数段指含进面与录取人数的 bands 数据；录取分指拟录取初试分统计。", style = styles.footnote, color = colors.onSurfaceVariant)
        }
    }
    }
}

@Composable
fun Detail(lib: Library, p: Program, back: Boolean, onReturn: (() -> Unit)? = null,
           heading: String? = null, switcher: (@Composable () -> Unit)? = null) {
    val saved = p.id in lib.saved
    var section by rememberSaveable(p.id) { mutableIntStateOf(0) }
    val detailList = rememberLazyListState()
    LaunchedEffect(section, p.id) {
        if (detailList.firstVisibleItemIndex > 0) detailList.scrollToItem(0)
    }
    MochiLazyCompactTitleScaffold(
        title = heading ?: if (back) "专业详情" else p.school,
        listState = detailList,
        navigationIcon = if (back) ({ MochiBackButton(onClick = onReturn) }) else null,
        actions = {
            MochiBarGroup(navId = "actions") {
                MochiBarGroupItem({ lib.toggleFavorite(p) }, navId = "favorite", contentKey = saved) {
                    MochiIonicon("bookmark", style = if (saved) MochiIconStyle.Filled else MochiIconStyle.Outline,
                        contentDescription = if (saved) "取消收藏" else "收藏")
                }
            }
        },
        contentSpacing = 16.dp
    ) {
        if (switcher != null) item("projectPicker") { switcher() }
        item("hero") { ProgramHero(lib, p) }
        item("sections") {
            MochiSegmentedControl(section, { section = it }, persistentListOf("招生概览", "录取分析", "调剂统计", "考试科目"), Modifier.fillMaxWidth())
        }
        when (section) {
            0 -> item("overviewTab") { ProgramOverviewTab(lib, p) }
            1 -> item("analysisTab") {
                if (p.admissions.isEmpty()) {
                    MochiEmptyState("还没有录取分析数据", message = "本机暂未收录该项目的拟录取分数或报录统计。")
                } else ProgramAnalysis(lib, p)
            }
            2 -> item("transferTab") { ProgramTransferTab(lib, p) }
            else -> item("examTab") { ExamSubjectsTab(lib, p) }
        }
        if (saved) item("note") {
            var note by rememberSaveable(p.id) { mutableStateOf(lib.note(p.id)) }
            MochiTextField(note, {
                note = it
                lib.writeNote(p.id, it)
            }, Modifier.fillMaxWidth(), placeholder = "添加择校备注", singleLine = false, maxLength = 500)
        }
    }
}
