package cn.beacon

import kotlin.math.roundToInt

private val ZONE_A = setOf("北京", "天津", "河北", "山西", "辽宁", "吉林", "黑龙江", "上海", "江苏", "浙江",
    "安徽", "福建", "江西", "山东", "河南", "湖北", "湖南", "广东", "重庆", "四川", "陕西")
private val ZONE_B = setOf("内蒙古", "广西", "海南", "贵州", "云南", "西藏", "甘肃", "青海", "宁夏", "新疆")

fun schoolZone(area: String): String? {
    val key = area.removeSuffix("市").removeSuffix("省")
    return when (key) {
        in ZONE_A -> "A区"
        in ZONE_B -> "B区"
        else -> null
    }
}

fun areaZoneLabel(area: String): String {
    val key = area.removeSuffix("市").removeSuffix("省")
    return when (key) {
        in ZONE_A -> "$area · A区"
        in ZONE_B -> "$area · B区"
        else -> area
    }
}

internal val NATIONAL_EXAM_CODES = setOf(
    "101", "199", "201", "202", "203", "204", "301", "302", "303", "306", "307",
    "311", "312", "313", "314", "315", "396", "397", "398", "408", "497", "498"
)

fun paperCode(paper: String): String = Regex("\\d{3}").find(paper)?.value ?: paper.take(3)
fun paperTitle(paper: String): String =
    paper.replace(Regex("^\\s*\\d{3,4}\\s*"), "").trim().ifBlank { paper.trim() }
fun isNationalExam(paper: String): Boolean = paperCode(paper) in NATIONAL_EXAM_CODES

fun slotLabelsFor(papers: List<String>): List<String> =
    if (papers.firstOrNull()?.let(::paperCode) == "199") listOf("管理类联考", "外国语")
    else listOf("政治", "外语", "业务课一", "业务课二")

fun identityKey(p: Program): String = "${p.school}|${p.code}|${p.mode}|${p.degree}"

//同一专业同年跨院系多条记录时按年份合并求和，避免跨年比较只取其中一行
fun yearlyExamPlans(p: Program, all: List<Program>): List<Pair<Int, Int>> =
    all.filter { identityKey(it) == identityKey(p) && it.plan != null }
        .groupBy { it.year }
        .map { (year, rows) -> year to rows.sumOf { it.plan ?: 0 } }
        .sortedBy { it.first }

private val SELF_MARKING_SCHOOLS = setOf(
    "清华大学", "北京大学", "中国人民大学", "北京航空航天大学", "北京理工大学", "北京师范大学", "中国农业大学",
    "南开大学", "天津大学", "大连理工大学", "东北大学", "吉林大学", "哈尔滨工业大学", "复旦大学", "同济大学",
    "上海交通大学", "南京大学", "东南大学", "浙江大学", "中国科学技术大学", "厦门大学", "山东大学", "武汉大学",
    "华中科技大学", "湖南大学", "中南大学", "中山大学", "华南理工大学", "四川大学", "重庆大学", "电子科技大学",
    "西安交通大学", "西北工业大学", "兰州大学"
)

fun isSelfMarking(school: String): Boolean = school in SELF_MARKING_SCHOOLS

data class RiskInfo(val text: String, val severe: Boolean)

fun programRisks(p: Program, all: List<Program>): List<RiskInfo> {
    val out = ArrayList<RiskInfo>()
    if (p.plan == 0) {
        out += RiskInfo(if ((p.recommendedPlan ?: 0) > 0) "仅招推免" else "统考 0 人", true)
    } else if (p.plan != null && p.plan <= 2) {
        out += RiskInfo("统考仅 ${p.plan} 人", true)
    }
    val share = p.pushFreeShare
    if (share != null && share >= 0.5f) {
        out += RiskInfo("推免占比 ${(share * 100).roundToInt()}%", false)
    }
    val prevPlan = yearlyExamPlans(p, all).lastOrNull { it.first < p.year }?.second
    if (p.plan != null && prevPlan != null && prevPlan > 0 && p.plan < prevPlan) {
        val pct = ((prevPlan - p.plan) * 100.0 / prevPlan).roundToInt()
        out += RiskInfo("缩招 $pct%", pct >= 30)
    }
    return out
}

fun trackForIndex(p: Program, index: Int, name: String? = null): Track =
    (name?.let { n -> p.tracks.firstOrNull { it.name == n } }) ?: p.tracks.getOrElse(index.coerceIn(0, (p.tracks.size - 1).coerceAtLeast(0))) { p.tracks.first() }

fun examChangeNote(p: Program, all: List<Program>, trackIndex: Int = 0): String? {
    val prev = all.filter { identityKey(it) == identityKey(p) && it.year < p.year && it.tracks.isNotEmpty() }
        .maxByOrNull { it.year } ?: return null
    val curTrack = p.tracks.getOrNull(trackIndex) ?: p.tracks.first()
    val prevTrack = trackForIndex(prev, trackIndex, curTrack.name)
    val curAll = curTrack.papers.map(::paperCode).toSet()
    val prevAll = prevTrack.papers.map(::paperCode).toSet()
    if ("408" in curAll && "408" !in prevAll) return "${prev.year} → ${p.year} 年改考统考 408"
    val curPapers = curTrack.papers
    val prevPapers = prevTrack.papers
    val labels = slotLabelsFor(curPapers)
    val count = maxOf(curPapers.size, prevPapers.size)
    val changes = (0 until count).mapNotNull { i ->
        val a = prevPapers.getOrNull(i)?.let(::paperCode) ?: "无"
        val b = curPapers.getOrNull(i)?.let(::paperCode) ?: "无"
        if (a == b) null else Triple(labels.getOrElse(i) { "科目${i + 1}" }, a, b)
    }
    if (changes.isEmpty()) return null
    val (slot, a, b) = changes.first()
    val suffix = if (changes.size > 1) " 等 ${changes.size} 科调整" else ""
    return "${prev.year} → ${p.year} 年${slot}由 $a 改为 $b$suffix"
}

fun urlHost(url: String): String =
    runCatching { java.net.URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")
