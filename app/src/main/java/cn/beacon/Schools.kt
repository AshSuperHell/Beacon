package cn.beacon

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import org.json.JSONArray
import ui.feice.mochi.basic.*
import ui.feice.mochi.effect.content.MochiBlurCrossfade
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.*

data class School(
    val name: String, val area: String, val city: String, val owner: String,
    val tier: String, val subjects: String, val identifier: String
) {
    val location = if (city.isEmpty() || city == area + "市") area else "$area  $city"
    val category = when (tier) {
        "985" -> "985 / 211"
        "其他单位" -> "研招单位"
        else -> tier
    }
    val description = if (subjects.isEmpty()) category else "$category   双一流"
    val search = "$name ${aliases[name].orEmpty()} $location $owner $identifier $subjects $description"
    fun inGroup(group: String) = when (group) {
        "211" -> tier == "211" || tier == "985"
        "双非双一流" -> tier == "双非" && subjects.isNotEmpty()
        "双一流" -> subjects.isNotEmpty()
        else -> group == tier
    }
}

//名录只补全校情，是否出现在列表由数据库项目决定
fun readDirectory(context: Context): Map<String, School> {
    val array = JSONArray(context.assets.open("schools.json").bufferedReader().use { it.readText() })
    return List(array.length()) { i ->
        val row = array.getJSONObject(i)
        School(row.getString("name"), row.getString("area"), row.optString("city"), row.optString("owner"),
            row.getString("tier"), row.optString("subjects"), row.optString("identifier"))
    }.associateBy { it.name }
}

@Composable
fun Schools(lib: Library, wide: Boolean, open: (School) -> Unit, show: (Program) -> Unit, askBeacon: (String) -> Unit = {}) {
    var tier by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf("") }
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val counts = remember(lib.programs) { lib.programs.groupingBy { it.school }.eachCount() }
    val results = remember(lib.schools, counts, query, tier, kind, lib.followed, lib.loading) {
        val words = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        if (lib.loading) emptyList() else lib.schools.filter { s ->
            (kind != 1 || s.name in lib.followed) &&
                (tier.isEmpty() || s.inGroup(tier)) && words.all { s.search.contains(it, true) }
        }.sortedWith(compareByDescending<School> { it.name in lib.followed }
            .thenByDescending { counts[it.name] ?: 0 }
            .thenBy { it.name })
    }
    val current = results.find { it.name == selected } ?: results.firstOrNull()
    val filters = listOf(tier).filter(String::isNotBlank)
    val reset = { tier = "" }
    LaunchedEffect(query, kind, filters) {
        if (list.firstVisibleItemIndex > 0) list.scrollToItem(0)
    }
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground())) {
        MochiLazyCompactTitleScaffold(
            title = "院校库", modifier = if (wide) Modifier.fillMaxWidth(.38f) else Modifier.fillMaxWidth(),
            listState = list, contentSpacing = 12.dp,
            actions = { MochiBarButton(if (filters.isEmpty()) "筛选" else "筛选 ${filters.size}",
                { filterOpen = true }, navId = "schoolFilters") },
            searchBar = { MochiSearchBar(query, { query = it }, placeholder = "校名、省市或建设学科") }
        ) {
            item {
                MochiSegmentedControl(kind, { kind = it }, persistentListOf("全部院校", "已关注"), Modifier.fillMaxWidth())
            }
            if (filters.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(filters.joinToString(" · "), Modifier.weight(1f), color = colors.primary, style = styles.footnote)
                    Text("清除", Modifier.clickable { reset() }.padding(5.dp), color = colors.primary, style = styles.footnote)
                }
            }
            if (results.isEmpty()) item {
                MochiEmptyState(when {
                    lib.error -> "读取数据失败"
                    lib.loading -> "正在加载院校"
                    kind == 1 && lib.followed.isEmpty() -> "还没有关注院校"
                    lib.schools.isEmpty() -> "数据库还没有招生项目"
                    else -> "没有匹配的院校"
                }, action = {
                    if (lib.schools.isNotEmpty()) MochiButton({ reset(); kind = 0; query = "" }) { Text("全部院校") }
                })
            }
            if (results.isNotEmpty()) {
                mochiListSection("universities", "已收录 ${results.size} 所") {
                    rows(results, key = { it.name }) { s ->
                        val active = wide && current == s
                        val subtitle = listOf(s.city.ifEmpty { s.area }, s.description).filter { it.isNotEmpty() }
                        MochiListRow(s.name, subtitle = subtitle.joinToString("  ·  "),
                            colors = MochiListDefaults.colors(content = if (active) colors.primary else colors.onSurface),
                            chevron = !wide,
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (s.name in lib.followed) MochiIonicon("star", tint = colors.primary, size = 15.dp, contentDescription = "已关注")
                                    Text("${counts[s.name] ?: 0} 项", color = colors.primary, style = styles.subhead)
                                    if (active) MochiIonicon("chevron-forward-outline", tint = colors.primary, size = 18.dp)
                                }
                            },
                            onClick = { selected = s.name; if (!wide) open(s) })
                    }
                }
            }
        }
        if (wide) {
            Spacer(Modifier.width(1.dp).fillMaxHeight().background(colors.outlineVariant.copy(alpha = .5f)))
            if (current != null) MochiBlurCrossfade(current, Modifier.fillMaxSize()) { school ->
                key(school.name) { SchoolProfile(lib, school, false, show, askBeacon = askBeacon) }
            } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                MochiIonicon("school-outline", size = 64.dp, tint = colors.outlineVariant)
            }
        }
        }
        SidePanelOverlay(open = filterOpen, onClose = { filterOpen = false }) { panelModifier ->
            FilterPanel(
                modifier = panelModifier,
                count = results.size,
                onClose = { filterOpen = false },
                reset = reset,
            ) {
                ChoiceGroup("院校类别", listOf("985", "211", "双一流", "双非", "双非双一流", "其他单位"), tier) { tier = it }
            }
        }
    }
}

@Composable
fun SchoolProfile(
    lib: Library,
    school: School,
    back: Boolean,
    show: (Program) -> Unit,
    askBeacon: (String) -> Unit,
) {
    val programs = remember(lib.programs, school) { lib.programs.filter { it.school == school.name } }
    val docs = remember(lib.documents, school) { lib.documents.filter { it.school == school.name } }
    val styles = MochiTheme.textStyles
    val following = school.name in lib.followed
    var tab by rememberSaveable(school.name) { mutableIntStateOf(0) }
    var query by rememberSaveable(school.name) { mutableStateOf("") }
    var dataMode by rememberSaveable { mutableStateOf("目录") }
    val tabs = if (programs.isEmpty()) persistentListOf("院校信息", "招生公告")
        else persistentListOf("专业目录", "院校信息", "招生公告")
    val list = rememberLazyListState()
    val groups = remember(programs, query) {
        val terms = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        programs.filter { it.matches(terms, "全部") }.sortedWith(compareBy<Program> { it.dept }.thenBy { it.code })
            .groupBy { it.college }
    }
    var dataOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(tab) { list.scrollToItem(0) }
    Box(Modifier.fillMaxSize()) {
    MochiLazyCompactTitleScaffold(
        title = "院校详情", contentSpacing = 14.dp, listState = list,
        navigationIcon = if (back) ({ MochiBackButton() }) else null,
        actions = { MochiBarButton(if (following) "取消关注" else "关注", { lib.follow(school.name) }, navId = "follow") }
    ) {
        item("profile") {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(Ocean, Color(0xFF194B83)))).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(school.name, color = Color.White, style = styles.headlineMedium.copy(fontWeight = FontWeight.Bold))
                Text(listOf(school.location, school.description).filter { it.isNotEmpty() }.joinToString("   ·   "),
                    color = Mist, style = styles.subhead)
                if (programs.isNotEmpty()) {
                    val latest = programs.maxOf { it.year }
                    val recent = programs.filter { it.year == latest }
                    val plans = recent.distinctBy { if (it.sharedPlan) it.dept + it.mode else it.id }
                    val planTitle = if (recent.first().planScope == "统考计划") "$latest 统考计划" else "$latest 拟招含推免"
                    Spacer(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(1.dp).background(Mist.copy(alpha = .2f)))
                    Row(Modifier.fillMaxWidth()) {
                        listOf("院系" to recent.distinctBy { it.dept }.size, "项目" to recent.size,
                            planTitle to plans.sumOf { it.plan }).forEach { (label, v) ->
                            Column(Modifier.weight(if (label == planTitle) 1.5f else 1f)) {
                                Text("$v", color = Color.White, style = styles.titleLarge.copy(fontWeight = FontWeight.Bold))
                                Text(label, color = Mist, style = styles.footnote)
                            }
                        }
                    }
                }
            }
        }
        item("tabs") { MochiSegmentedControl(tab, { tab = it }, tabs, Modifier.fillMaxWidth()) }
        when (tabs[tab]) {
            "专业目录" -> {
                item("findProgram") {
                    MochiSearchBar(query, { query = it }, placeholder = "在本校查找专业、院系或代码")
                }
                if (groups.isEmpty()) item { MochiEmptyState("本校没有匹配的专业") }
                groups.forEach { (college, items) ->
                    mochiListSection("dept:$college", college) {
                        rows(items, key = { it.id }) { p ->
                            MochiListRow(p.name, subtitle = "${p.code}  ·  ${p.degree}  ·  ${p.mode}",
                                value = if (p.sharedPlan) null else "${p.plan} 人", chevron = true, onClick = { show(p) })
                        }
                    }
                }
            }
            "院校信息" -> {
                item {
                    MochiListSection(header = "基本信息") {
                        if (school.owner.isNotBlank()) MochiListRow("主管部门", value = school.owner)
                        if (school.identifier.isNotBlank()) MochiListRow("学校标识码", value = school.identifier)
                        if (school.subjects.isNotBlank()) MochiListRow("双一流建设学科", subtitle = school.subjects)
                    }
                }
                item {
                    MochiListSection(header = "招生资料", footer = "资料直接取自本机数据库，需要更多院校数据可让 Beacon 联网获取。") {
                        if (programs.isEmpty()) {
                            MochiListRow("专业与录取数据", value = "待收录")
                        } else {
                            programs.maxByOrNull { it.year }?.let { p ->
                                MochiListRow("${p.year} 年招生专业目录",
                                    subtitle = "共 ${programs.count { it.year == p.year }} 个项目",
                                    chevron = true, onClick = { dataMode = "目录"; dataOpen = true })
                                MochiListRow("${p.year} 年${p.planLabel}",
                                    subtitle = "查看各专业招生人数",
                                    value = "${programs.filter { it.year == p.year }.sumOf { it.plan }} 人",
                                    chevron = true, onClick = { dataMode = "计划"; dataOpen = true })
                            }
                        }
                    }
                }
            }
            "招生公告" -> {
                if (docs.isEmpty()) item {
                    MochiEmptyState("本校还没有保存资料",
                        message = "让 Beacon 联网获取官网公告或招生页面，原文会保存到本机资料库。",
                        action = {
                            MochiButton({
                                askBeacon("请联网获取${school.name}最新的招生公告或招生资料，保存原文并简要整理。")
                            }) { Text("让 Beacon 获取") }
                        })
                } else {
                    item {
                        MochiListSection {
                            MochiListRow("让 Beacon 更新资料", subtitle = "联网抓取原文并保存到本机",
                                chevron = true, onClick = {
                                    askBeacon("请联网获取${school.name}最新的招生公告或招生资料，保存原文并简要整理。")
                                })
                        }
                    }
                    mochiListSection("savedDocs", "已保存 ${docs.size} 份") {
                        rows(docs, key = { it.url }) { doc ->
                            MochiListRow(
                                doc.title,
                                subtitle = listOf(doc.category, doc.date).filter { it.isNotBlank() }.joinToString("  ·  "),
                                chevron = true,
                                onClick = { lib.open(doc.url, doc.title) },
                            )
                        }
                    }
                }
            }
        }
    }
    SidePanelOverlay(open = dataOpen, onClose = { dataOpen = false }) { panelModifier ->
        SchoolDataPane(
            programs = programs,
            dataMode = dataMode,
            schoolName = school.name,
            modifier = panelModifier,
            onClose = { dataOpen = false },
        )
    }
    }
}

@Composable
private fun SchoolDataPane(
    programs: List<Program>,
    dataMode: String,
    schoolName: String,
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
) {
    val styles = MochiTheme.textStyles
    val grouped = remember(programs, dataMode) {
        programs.sortedWith(compareByDescending<Program> { it.year }.thenBy { it.dept }.thenBy { it.code })
            .groupBy { "${it.year} · ${it.college}" }
    }
    SidePanelFrame(
        title = if (dataMode == "计划") "${schoolName}招生计划" else "${schoolName}招生专业目录",
        onClose = onClose,
        closeNavId = "closeSchoolData",
        modifier = modifier,
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("summary") {
                val latest = programs.maxOfOrNull { it.year } ?: 0
                Text(
                    if (dataMode == "计划") "$latest 年共 ${programs.count { it.year == latest }} 个项目，以下人数按解析口径展示。"
                    else "$latest 年共 ${programs.count { it.year == latest }} 个招生项目，数据来自本机数据库。",
                    Modifier.padding(horizontal = 4.dp),
                    style = styles.subhead,
                    color = MochiTheme.colorScheme.onSurfaceVariant,
                )
            }
            grouped.forEach { (college, items) ->
                item(college) {
                    MochiListSection(header = college) {
                        items.forEach { p ->
                            MochiListRow(
                                "${p.code} ${p.name}",
                                subtitle = "${p.degree} · ${p.mode} · ${p.planLabel}",
                                value = "${p.plan} 人",
                            )
                        }
                    }
                }
            }
        }
    }
}
