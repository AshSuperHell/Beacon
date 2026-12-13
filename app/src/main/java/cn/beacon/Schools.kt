package cn.beacon

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import ui.feice.mochi.basic.*
import ui.feice.mochi.effect.content.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.*

private const val DIRECTORY = "https://www.moe.gov.cn/jyb_xxgk/s5743/s5744/202606/t20260618_1441074.html"
private const val DISCIPLINES = "https://www.moe.gov.cn/srcsite/A22/s7065/202202/t20220211_598710.html"
private const val GRADUATE = "https://yz.chsi.com.cn/zsml/dw.do"

data class School(
    val name: String, val area: String, val city: String, val owner: String,
    val tier: String, val subjects: String, val url: String, val identifier: String
) {
    val location = if (city.isEmpty() || city == area + "市") area else "$area  $city"
    val category = when (tier) {
        "985" -> "985 / 211"
        "其他单位" -> "研招单位"
        else -> tier
    }
    val description = if (subjects.isEmpty()) category else "$category   双一流"
    val search = "$name ${aliases[name].orEmpty()} $location $owner $identifier $subjects $description"
    fun inGroup(group: String, followed: Set<String>) = when (group) {
        "全部" -> true
        "211" -> tier == "211" || tier == "985"
        "双非双一流" -> tier == "双非" && subjects.isNotEmpty()
        "双一流" -> subjects.isNotEmpty()
        "已关注" -> name in followed
        "有公告入口" -> url.isNotEmpty()
        else -> group == tier
    }
}

fun readSchools(context: Context): List<School> {
    val array = JSONArray(context.assets.open("schools.json").bufferedReader().use { it.readText() })
    return List(array.length()) { i ->
        val row = array.getJSONObject(i)
        School(row.getString("name"), row.getString("area"), row.optString("city"), row.optString("owner"),
            row.getString("tier"), row.optString("subjects"), row.optString("url"), row.optString("identifier"))
    }
}

@Composable
fun Schools(lib: Library, wide: Boolean, open: (School) -> Unit, show: (Program) -> Unit) {
    var filter by rememberSaveable { mutableStateOf("全部") }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val indexed = remember(lib.programs) { lib.programs.map { it.school }.toSet() }
    val results = remember(lib.schools, indexed, query, filter, lib.followed) {
        val words = query.trim().split(Regex("\\s+"))
        lib.schools.filter { s -> s.inGroup(filter, lib.followed) && words.all { s.search.contains(it, true) } }
            .sortedWith(compareByDescending<School> { it.name in indexed }
                .thenByDescending { it.subjects.isNotEmpty() }
                .thenByDescending { it.url.isNotEmpty() })
    }
    val current = results.find { it.name == selected } ?: results.firstOrNull()
    LaunchedEffect(query, filter) {
        if (list.firstVisibleItemIndex > 0) list.scrollToItem(0)
    }
    Row(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground())) {
        MochiLazyCompactTitleScaffold(
            title = "院校库", modifier = if (wide) Modifier.fillMaxWidth(.39f) else Modifier.fillMaxWidth(),
            listState = list, contentSpacing = 12.dp,
            actions = { MochiBarButton(if (filter == "已关注") "全部" else "已关注", {
                filter = if (filter == "已关注") "全部" else "已关注"
            }, navId = "following") },
            searchBar = { MochiSearchBar(query, { query = it }, placeholder = "学校、省市或建设学科") }
        ) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("全部","985","211","双非","双非双一流","双一流","其他单位","有公告入口").forEach { name ->
                        MochiChip(name, filter == name, { filter = name })
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    MochiCounterText(results.size.toLong(), color = colors.primary, style = styles.titleMedium)
                    Text(" 个院校及单位", style = styles.subhead)
                    Spacer(Modifier.weight(1f))
                    Text("本科名单与研招索引", color = colors.onSurfaceVariant, style = styles.footnote)
                }
            }
            if (results.isEmpty()) item {
                MochiEmptyState(when {
                    lib.error -> "读取目录失败"
                    lib.loading -> "正在加载院校"
                    filter == "已关注" && lib.followed.isEmpty() -> "还没有关注院校"
                    else -> "没有匹配的院校"
                }, action = { MochiButton({ filter = "全部"; query = "" }) { Text("全部院校") } })
            }
            mochiListSection("universities") {
                rows(results, key = { it.name }) { s ->
                    val active = wide && current == s
                    MochiListRow(s.name, subtitle = "${s.location}    ${s.description}",
                        colors = MochiListDefaults.colors(content = if (active) colors.primary else colors.onSurface),
                        chevron = !wide,
                        trailing = {
                            if (s.name in lib.followed) MochiIonicon("star", tint = colors.primary, size = 18.dp, contentDescription = "已关注")
                            else if (s.name in indexed) Text("有专业", color = colors.primary, style = styles.footnote)
                            else if (active) MochiIonicon("chevron-forward-outline", tint = colors.primary, size = 18.dp)
                        },
                        onClick = { selected = s.name; if (!wide) open(s) })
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

@Composable
fun SchoolProfile(lib: Library, school: School, back: Boolean, show: (Program) -> Unit) {
    val programs = remember(lib.programs, school) { lib.programs.filter { it.school == school.name } }
    val styles = MochiTheme.textStyles
    val following = school.name in lib.followed
    val colors = MochiTheme.colorScheme
    var expanded by rememberSaveable(school.name) { mutableStateOf(false) }
    MochiLazyCompactTitleScaffold(
        title = "院校详情", contentSpacing = 16.dp,
        navigationIcon = if (back) ({ MochiBackButton() }) else null,
        actions = { MochiBarButton(if (following) "取消关注" else "关注", { lib.follow(school.name) }, navId = "follow") }
    ) {
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Ocean).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(school.description, color = Seafoam, style = styles.subhead)
                Text(school.name, color = Color.White, style = styles.headlineMedium.copy(fontWeight = FontWeight.Bold))
                Text(listOf(school.location, school.owner).filter { it.isNotEmpty() }.joinToString("    "),
                    color = Mist, style = styles.subhead)
                if (programs.isNotEmpty()) {
                    val latest = programs.maxOf { it.year }
                    val recent = programs.filter { it.year == latest }
                    Spacer(Modifier.fillMaxWidth().height(1.dp).background(Mist.copy(alpha = .2f)))
                    val plans = recent.distinctBy { if (it.sharedPlan) it.dept + it.mode else it.id }
                    Text("$latest 年本机已收录    ${recent.first().planLabel}", color = Mist, style = styles.footnote)
                    Text("${recent.distinctBy { it.dept }.size} 个院系    ${recent.size} 个项目    计划 ${plans.sumOf { it.plan }} 人",
                        color = Color.White, style = styles.titleMedium)
                }
            }
        }
        if (school.subjects.isNotBlank()) item {
            MochiListCard {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp).clickable { lib.open(DISCIPLINES) },
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ChartTitle("第二轮双一流建设学科", "ribbon-outline")
                    Text(school.subjects, color = colors.onSurfaceVariant, style = styles.subhead)
                }
            }
        }
        if (school.url.isNotEmpty()) {
            item("manual") { UpdatePanel(lib, school) }
            val cached = lib.records[school.url]?.savedNotices().orEmpty()
            if (cached.isNotEmpty()) mochiListSection("cached", "已保存的公告索引") {
                rows(cached, key = { it.url }) { notice ->
                    MochiListRow(notice.date, subtitle = notice.title, chevron = true, onClick = { lib.open(notice.url) })
                }
            }
        }
        if (programs.isNotEmpty()) {
            mochiListSection("programs", "本机招生项目") {
                rows(if (expanded) programs else programs.take(4), key = { it.id }) { p ->
                    MochiListRow(p.name, subtitle = "${p.year}   ${p.code}   ${p.mode}\n${p.college}",
                        value = "${if (p.sharedPlan) "院系 " else ""}${p.plan} 人", chevron = true, onClick = { show(p) })
                }
                if (programs.size > 4) row {
                    MochiListRow(if (expanded) "收起" else "查看全部 ${programs.size} 个项目", onClick = { expanded = !expanded })
                }
            }
        }
        item {
            CutoffSource.entries.find { it.school == school.name }?.let { UpdatePanel(lib, cutoff = it) }
        }
        item {
            MochiListSection(header = "招生信息", footer = "院校库合并教育部 2026 年普通本科学校名单和研招网公告索引。招生资格与专业以当年目录为准。双非指未列入原 985、211 工程的普通本科高校。") {
                if (programs.isEmpty()) MochiListRow("本地专业与录取数据", value = "待收录")
                if (school.url.isNotEmpty()) MochiListRow("研招网院校公告", onClick = { lib.open(school.url) }, chevron = true)
                MochiListRow("研招网硕士专业目录", onClick = { lib.open(GRADUATE) }, chevron = true)
                if (school.identifier.isNotEmpty()) MochiListRow("学校标识码", value = school.identifier, onClick = { lib.open(DIRECTORY) })
            }
        }
    }
}
