package cn.beacon

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URI
import ui.feice.mochi.basic.*
import ui.feice.mochi.effect.content.MochiBlurCrossfade
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.*

data class School(
    val name: String, val area: String, val city: String, val owner: String,
    val tier: String, val subjects: String, val identifier: String,
    val website: String = "", val logo: String = "",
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

fun SchoolProfileRow.toSchool() = School(school, area, city, owner, tier, subjects, identifier, website, logo)

fun defaultSchoolProfile(name: String, area: String = "") = SchoolProfileRow(
    name, area, "", "", "", "", "", SCHOOL_WEBSITES[name].orEmpty(), "", 0,
)

//仅用于首次写入 SchoolProfile 数据库种子；界面读取一律走 Room 表
fun readDirectoryProfiles(context: Context): List<SchoolProfileRow> {
    val array = JSONArray(context.assets.open("schools.json").bufferedReader().use { it.readText() })
    return List(array.length()) { i ->
        val row = array.getJSONObject(i)
        val name = row.getString("name")
        SchoolProfileRow(name, row.optString("area"), row.optString("city"), row.optString("owner"),
            row.optString("tier"), row.optString("subjects"), row.optString("identifier"),
            row.optString("website").ifBlank { SCHOOL_WEBSITES[name].orEmpty() }, "", 0)
    }
}

val SCHOOL_WEBSITES = mapOf(
    "上海交通大学" to "https://www.sjtu.edu.cn",
    "南京邮电大学" to "https://www.njupt.edu.cn",
    "杭州电子科技大学" to "https://www.hdu.edu.cn",
    "上海工程技术大学" to "https://www.sues.edu.cn",
    "清华大学" to "https://www.tsinghua.edu.cn",
)

private fun copyText(context: Context, label: String, text: String, lib: Library) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    lib.toast.show("已复制 $text")
}

private val logoBitmapCache = java.util.Collections.synchronizedMap(mutableMapOf<String, ImageBitmap>())

private fun fetchBitmap(url: String, timeoutMs: Int = 8000): Bitmap? = runCatching {
    val conn = URI(url).toURL().openConnection() as HttpURLConnection
    conn.connectTimeout = timeoutMs
    conn.readTimeout = timeoutMs
    conn.instanceFollowRedirects = true
    try {
        conn.inputStream.use { stream -> BitmapFactory.decodeStream(stream) }
    } finally {
        conn.disconnect()
    }
}.getOrNull()

@Composable
private fun rememberSchoolLogo(source: String, workspace: Workspace): ImageBitmap? {
    val cacheKey = source
    var bitmap by remember(cacheKey) { mutableStateOf(logoBitmapCache[cacheKey]) }
    LaunchedEffect(cacheKey) {
        if (bitmap != null || source.isBlank()) return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) {
            val loaded = when {
                source.startsWith("http://") || source.startsWith("https://") -> fetchBitmap(source)
                else -> workspace.fileFor(source)?.let { BitmapFactory.decodeFile(it.absolutePath) }
            }
            loaded?.asImageBitmap()?.also { logoBitmapCache[cacheKey] = it }
        }
    }
    return bitmap
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun MultiSelectFilterChip(
    filterKey: String,
    title: String,
    options: List<String>,
    selected: Set<String>,
    openFilter: String?,
    onOpenChange: (String?) -> Unit,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val active = selected.isNotEmpty()
    val label = when {
        selected.size == 1 -> selected.first()
        active -> "$title ${selected.size}"
        else -> title
    }
    MochiPopoverButton(
        expanded = openFilter == filterKey,
        onExpandedChange = { open -> onOpenChange(if (open) filterKey else null) },
        width = 248.dp,
        contentPadding = PaddingValues(vertical = 6.dp),
        buttonPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
        buttonMinHeight = 36.dp,
        popover = {
            options.forEach { option ->
                Row(
                    Modifier.fillMaxWidth().clickable { onToggle(option) }.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MochiCheckbox(checked = option in selected, onCheckedChange = null)
                    Text(option, style = styles.body, color = colors.onSurface)
                }
            }
            if (active) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .4f)))
                Box(
                    Modifier.fillMaxWidth().clickable { onClear() }.padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("清空此项筛选", style = styles.subhead.copy(fontWeight = FontWeight.Medium), color = colors.primary)
                }
            }
        },
    ) {
        Text(
            label,
            style = styles.subhead.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
            color = if (active) colors.primary else colors.onSurface,
            maxLines = 1,
        )
        Spacer(Modifier.width(3.dp))
        MochiIonicon(
            if (openFilter == filterKey) "chevron-up-outline" else "chevron-down-outline",
            size = 13.dp,
            tint = if (active) colors.primary else colors.onSurfaceVariant,
        )
    }
}

@Composable
fun Schools(lib: Library, wide: Boolean, open: (School) -> Unit, show: (Program) -> Unit) {
    var zones by rememberSaveable { mutableStateOf(setOf<String>()) }
    var tiers by rememberSaveable { mutableStateOf(setOf<String>()) }
    var selfMark by rememberSaveable { mutableStateOf(setOf<String>()) }
    var followState by rememberSaveable { mutableStateOf(setOf<String>()) }
    var openFilter by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val counts = remember(lib.programs) { lib.programs.groupingBy { it.school }.eachCount() }

    fun toggle(set: Set<String>, value: String) = if (value in set) set - value else set + value
    val activeCount = zones.size + tiers.size + selfMark.size + followState.size
    val reset = {
        zones = emptySet(); tiers = emptySet(); selfMark = emptySet(); followState = emptySet()
    }

    val results = remember(lib.schools, counts, query, zones, tiers, selfMark, followState, lib.followed, lib.loading) {
        val words = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        if (lib.loading) emptyList() else lib.schools.filter { s ->
            (zones.isEmpty() || schoolZone(s.area) in zones) &&
                (tiers.isEmpty() || tiers.any { s.inGroup(it) }) &&
                (selfMark.isEmpty() || ("自划线" in selfMark && isSelfMarking(s.name)) || ("非自划线" in selfMark && !isSelfMarking(s.name))) &&
                (followState.isEmpty() || ("已关注" in followState && s.name in lib.followed) || ("未关注" in followState && s.name !in lib.followed)) &&
                words.all { s.search.contains(it, true) }
        }.sortedWith(compareByDescending<School> { it.name in lib.followed }
            .thenByDescending { counts[it.name] ?: 0 }
            .thenBy { it.name })
    }
    val current = results.find { it.name == selected } ?: results.firstOrNull()
    LaunchedEffect(query, zones, tiers, selfMark, followState) {
        if (list.firstVisibleItemIndex > 0) list.scrollToItem(0)
    }
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground())) {
            MochiLazyCompactTitleScaffold(
                title = "院校库", modifier = if (wide) Modifier.fillMaxWidth(.38f) else Modifier.fillMaxWidth(),
                listState = list, contentSpacing = 12.dp,
                actions = {
                    if (activeCount > 0) MochiBarButton("重置", reset, navId = "resetSchoolFilters")
                },
                searchBar = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MochiSearchBar(query, { query = it }, placeholder = "校名、省市或建设学科")
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MultiSelectFilterChip(
                                "zone", "AB区", listOf("A区", "B区"), zones, openFilter,
                                { openFilter = it }, { zones = toggle(zones, it) }, { zones = emptySet() },
                            )
                            MultiSelectFilterChip(
                                "tier", "985/211", listOf("985", "211", "双一流", "双非", "其他单位"), tiers, openFilter,
                                { openFilter = it }, { tiers = toggle(tiers, it) }, { tiers = emptySet() },
                            )
                            MultiSelectFilterChip(
                                "selfMark", "自划线", listOf("自划线", "非自划线"), selfMark, openFilter,
                                { openFilter = it }, { selfMark = toggle(selfMark, it) }, { selfMark = emptySet() },
                            )
                            MultiSelectFilterChip(
                                "follow", "关注", listOf("已关注", "未关注"), followState, openFilter,
                                { openFilter = it }, { followState = toggle(followState, it) }, { followState = emptySet() },
                            )
                        }
                    }
                }
            ) {
                if (results.isEmpty()) item {
                    MochiEmptyState(when {
                        lib.error -> "读取数据失败"
                        lib.loading -> "正在加载院校"
                        lib.schools.isEmpty() -> "数据库还没有招生项目"
                        else -> "没有匹配的院校"
                    }, action = {
                        if (lib.schools.isNotEmpty() && (activeCount > 0 || query.isNotBlank())) {
                            MochiButton({ reset(); query = "" }) { Text("清除筛选") }
                        }
                    })
                }
                if (results.isNotEmpty()) {
                    mochiListSection("universities", "已收录 ${results.size} 所") {
                        rows(results, key = { it.name }) { s ->
                            val active = wide && current == s
                            val tags = listOfNotNull(
                                s.city.ifEmpty { s.area }.ifBlank { null },
                                schoolZone(s.area),
                                s.category.takeIf { it.isNotBlank() },
                            ).joinToString("  ·  ")
                            MochiListRow(s.name, subtitle = tags,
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
                    key(school.name) { SchoolProfile(lib, school, false, show) }
                } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MochiIonicon("school-outline", size = 64.dp, tint = colors.outlineVariant)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SchoolProfile(
    lib: Library,
    school: School,
    back: Boolean,
    show: (Program) -> Unit,
) {
    val context = LocalContext.current
    val programs = remember(lib.programs, school) { lib.programs.filter { it.school == school.name } }
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val following = school.name in lib.followed
    var tab by rememberSaveable(school.name) { mutableIntStateOf(0) }
    var query by rememberSaveable(school.name) { mutableStateOf("") }
    var subjectsExpanded by rememberSaveable(school.name) { mutableStateOf(false) }
    val tabs = if (programs.isEmpty()) persistentListOf("院校信息")
        else persistentListOf("专业目录", "院校信息")
    val list = rememberLazyListState()
    val groups = remember(programs, query) {
        val terms = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        programs.filter { it.matches(terms, "全部") }.sortedWith(compareBy<Program> { it.dept }.thenBy { it.code })
            .groupBy { it.college }
    }
    val subjectList = remember(school.subjects) {
        school.subjects.split(Regex("[、，,；;\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }
    }
    val website = lib.schoolProfiles[school.name]?.website ?: school.website
    val logoBitmap = rememberSchoolLogo(school.logo, lib.workspace)

    LaunchedEffect(tab) { list.scrollToItem(0) }
    Box(Modifier.fillMaxSize()) {
        MochiLazyCompactTitleScaffold(
            title = "院校详情", contentSpacing = 14.dp, listState = list,
            navigationIcon = if (back) ({ MochiBackButton() }) else null,
        ) {
            item("profile") {
                Column(
                    Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(26.dp))
                        .clip(RoundedCornerShape(26.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF0B2342), Color(0xFF15457E), Color(0xFF1D5B9F))))
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(
                            Modifier.size(78.dp)
                                .shadow(6.dp, RoundedCornerShape(20.dp))
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White)
                                .border(1.dp, Color.White.copy(alpha = .5f), RoundedCornerShape(20.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (logoBitmap != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = logoBitmap,
                                    contentDescription = "${school.name}校徽",
                                    modifier = Modifier.fillMaxSize().padding(9.dp),
                                    contentScale = ContentScale.Fit,
                                )
                            } else {
                                Box(
                                    Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFFEAF3FF), Color(0xFFD2E6FF)))),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        school.name.removeSuffix("大学").take(2),
                                        style = styles.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = Color(0xFF15457E),
                                    )
                                }
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(school.name, color = Color.White, style = styles.headlineMedium.copy(fontWeight = FontWeight.Bold))
                            if (school.owner.isNotBlank()) {
                                Text("主管部门：${school.owner}", color = Mist, style = styles.subhead, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (school.identifier.isNotBlank()) {
                                Text("标识码 ${school.identifier}", color = Mist.copy(alpha = .8f), style = styles.footnote)
                            }
                        }
                        Row(
                            Modifier.clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = .16f))
                                .clickable { lib.follow(school.name) }
                                .padding(horizontal = 13.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            MochiIonicon(
                                if (following) "star" else "star-outline",
                                size = 19.dp,
                                tint = if (following) Color(0xFFFFD166) else Color.White,
                                contentDescription = if (following) "取消关注" else "关注",
                            )
                            Text(
                                if (following) "已关注" else "关注",
                                color = Color.White,
                                style = styles.footnote.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }

                    //底部标签条：衬托城市、AB 区与层次标签
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = .11f)).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        val tags = listOfNotNull(
                            school.city.ifEmpty { school.area }.takeIf { it.isNotBlank() },
                            schoolZone(school.area),
                            school.category.takeIf { it.isNotBlank() },
                            if (school.subjects.isNotEmpty()) "双一流" else null,
                            if (isSelfMarking(school.name)) "自划线" else null,
                        )
                        tags.forEach { tag ->
                            Box(
                                Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = .15f))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(tag, color = Color.White, style = styles.footnote.copy(fontWeight = FontWeight.Medium))
                            }
                        }
                    }

                    if (programs.isNotEmpty()) {
                        val latest = programs.maxOf { it.year }
                        val recent = programs.filter { it.year == latest }
                        val knownExam = recent.mapNotNull { it.plan }
                        val planTitle = if (knownExam.size < recent.size) "$latest 已公布统考" else "$latest 统考计划"
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Mist.copy(alpha = .18f)))
                            Row(Modifier.fillMaxWidth()) {
                                listOf("院系" to recent.distinctBy { it.dept }.size, "项目" to recent.size,
                                    planTitle to knownExam.sum()).forEach { (label, v) ->
                                    Column(Modifier.weight(if (label == planTitle) 1.5f else 1f)) {
                                        Text("$v" + if (label == planTitle) " 人" else "", color = Color.White, style = styles.titleLarge.copy(fontWeight = FontWeight.Bold))
                                        Text(label, color = Mist, style = styles.footnote)
                                    }
                                }
                            }
                            if (knownExam.size < recent.size) {
                                Text("部分项目未单独公布统考名额，合计不含未公布项。", color = Mist, style = styles.footnote)
                            }
                        }
                    }

                    if (website.isNotBlank()) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = .16f))
                                .clickable {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(website)).addCategory(Intent.CATEGORY_BROWSABLE))
                                    }.onFailure { lib.toast.show("未找到可打开官网的浏览器") }
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MochiIonicon("globe-outline", size = 18.dp, tint = Seafoam)
                            Text("访问学校官网", color = Color.White, style = styles.subhead.copy(fontWeight = FontWeight.SemiBold))
                            Spacer(Modifier.weight(1f))
                            Text(website.removePrefix("https://").removePrefix("http://").trimEnd('/'),
                                color = Mist, style = styles.footnote, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            MochiIonicon("open-outline", size = 15.dp, tint = Mist)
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
                        item(key = "dept:$college") {
                            MochiListSection(header = college, footer = "长按专业行可复制专业代码。") {
                                items.forEachIndexed { index, p ->
                                    if (index > 0) {
                                        Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp)
                                            .background(colors.outlineVariant.copy(alpha = .45f)))
                                    }
                                    val risk = programRisks(p, lib.programs).firstOrNull()
                                    Column(
                                        Modifier.fillMaxWidth()
                                            .combinedClickable(
                                                onClick = { show(p) },
                                                onLongClick = { copyText(context, "专业代码", p.code, lib) },
                                            )
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                    ) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                p.name,
                                                Modifier.weight(1f),
                                                style = styles.body.copy(fontWeight = FontWeight.Medium),
                                                color = colors.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Text(
                                                    p.plan?.let { "统考 $it" } ?: "未单列",
                                                    style = styles.subhead,
                                                    color = colors.onSurfaceVariant,
                                                )
                                                MochiIonicon("chevron-forward-outline", size = 16.dp, tint = colors.outlineVariant)
                                            }
                                        }
                                        Row(
                                            Modifier.padding(top = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Box(
                                                Modifier.clip(RoundedCornerShape(6.dp))
                                                    .background(colors.primary.copy(alpha = .10f))
                                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                            ) {
                                                Text(
                                                    p.code,
                                                    style = styles.subhead.copy(fontWeight = FontWeight.SemiBold),
                                                    color = colors.primary,
                                                )
                                            }
                                            Text(
                                                "${p.degree}  ·  ${p.mode}",
                                                style = styles.footnote,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                        if (risk != null) {
                                            Row(Modifier.padding(top = 6.dp)) { RiskPill(risk.text, risk.severe) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                "院校信息" -> {
                    item("basicInfo") {
                        MochiListSection(header = "基本信息") {
                            if (school.owner.isNotBlank()) MochiListRow("主管部门", value = school.owner)
                            if (school.identifier.isNotBlank()) {
                                MochiListRow(
                                    "学校标识码",
                                    subtitle = "长按可复制",
                                    value = school.identifier,
                                    modifier = Modifier.combinedClickable(
                                        onClick = {},
                                        onLongClick = { copyText(context, "学校标识码", school.identifier, lib) },
                                    ),
                                )
                            }
                            if (school.location.isNotBlank()) MochiListRow("所在地区", value = school.location)
                            if (school.tier.isNotBlank()) MochiListRow("院校层次", value = school.category)
                            if (isSelfMarking(school.name)) MochiListRow("自划线高校", value = "是")
                        }
                    }
                    if (subjectList.isNotEmpty()) {
                        item("subjects") {
                            MochiListSection(header = "学科建设") {
                                MochiListRow(
                                    "双一流建设学科",
                                    onClick = { subjectsExpanded = !subjectsExpanded },
                                    trailing = {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text("${subjectList.size} 个", style = styles.subhead, color = colors.onSurfaceVariant)
                                            MochiIonicon(
                                                if (subjectsExpanded) "chevron-down-outline" else "chevron-forward-outline",
                                                size = 16.dp,
                                                tint = colors.onSurfaceVariant,
                                            )
                                        }
                                    },
                                )
                                if (subjectsExpanded) {
                                    subjectList.forEach { subject ->
                                        Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp)
                                            .background(colors.outlineVariant.copy(alpha = .4f)))
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Box(Modifier.size(6.dp).clip(CircleShape).background(colors.primary))
                                            Text(subject, style = styles.body, color = colors.onSurface)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

    }
}
