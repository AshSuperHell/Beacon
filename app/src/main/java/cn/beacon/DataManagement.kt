package cn.beacon

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme

private data class ProgramEditRequest(val originalId: String?)
private data class SchoolEditRequest(val originalSchool: String?)

private fun newProgramJson(): String = JSONObject().apply {
    put("school", "")
    put("area", "")
    put("year", 2027)
    put("dept", "")
    put("college", "")
    put("code", "")
    put("name", "")
    put("degree", "专硕")
    put("mode", "全日制")
    put("plan", 10)
    put("totalPlan", JSONObject.NULL)
    put("recommendedPlan", JSONObject.NULL)
    put("planNote", "")
    put("planEstimated", false)
    put("tracks", JSONArray().put(JSONObject().put("name", "研究方向").put("exam", "① 101 思想政治理论 ② 201 英语（一）").put("note", "")))
    put("lines", JSONArray())
    put("catalogUrl", "")
    put("planUrl", "")
    put("admissions", JSONArray())
}.toString(2)

private fun jsonField(obj: JSONObject, key: String): String =
    if (!obj.has(key) || obj.isNull(key)) "" else obj.optString(key, "")

private fun withJsonField(current: String, key: String, value: Any?): String {
    val obj = runCatching { JSONObject(current) }.getOrDefault(JSONObject())
    obj.put(key, value ?: JSONObject.NULL)
    return obj.toString(2)
}

@Composable
fun DataManagement(lib: Library, pick: () -> Unit, openBeacon: () -> Unit) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var programQuery by rememberSaveable { mutableStateOf("") }
    var schoolQuery by rememberSaveable { mutableStateOf("") }
    var programEdit by remember { mutableStateOf<ProgramEditRequest?>(null) }
    var schoolEdit by remember { mutableStateOf<SchoolEditRequest?>(null) }
    var confirmProgramId by remember { mutableStateOf<String?>(null) }
    var confirmSchool by remember { mutableStateOf<String?>(null) }

    val filteredPrograms = remember(lib.programs, programQuery) {
        val words = programQuery.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        lib.programs.filter { p ->
            words.all { w -> p.searchable.contains(w, true) || p.tracks.any { it.exam.contains(w, true) || it.name.contains(w, true) } }
        }.sortedWith(compareBy<Program> { it.school }.thenByDescending { it.year }.thenBy { it.code }.thenBy { it.mode })
    }
    val filteredSchools = remember(lib.schoolProfiles, schoolQuery) {
        val words = schoolQuery.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        lib.schoolProfiles.values.filter { s ->
            val text = "${s.school} ${s.area} ${s.city} ${s.owner} ${s.tier} ${s.identifier} ${s.website}"
            words.all { text.contains(it, true) }
        }.sortedBy { it.school }
    }

    Box(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground()), contentAlignment = Alignment.TopCenter) {
        MochiLazyCompactTitleScaffold(
            title = "数据管理",
            modifier = Modifier.widthIn(max = 1100.dp).fillMaxWidth(),
            navigationIcon = { MochiBackButton() },
            contentSpacing = 14.dp,
        ) {
            item("tabs") {
                MochiSegmentedControl(tab, { tab = it; confirmProgramId = null; confirmSchool = null },
                    persistentListOf("招生项目", "院校校情"), Modifier.fillMaxWidth())
            }
            item("toolbar") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MochiSearchBar(
                        if (tab == 0) programQuery else schoolQuery,
                        { if (tab == 0) { programQuery = it; confirmProgramId = null } else { schoolQuery = it; confirmSchool = null } },
                        placeholder = if (tab == 0) "搜索学校、专业名、代码、学院或年份" else "搜索学校、城市、主管部门、官网或标识码",
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MochiButton(
                            onClick = {
                                if (tab == 0) programEdit = ProgramEditRequest(null) else schoolEdit = SchoolEditRequest(null)
                            },
                            minHeight = 38.dp,
                        ) { Text(if (tab == 0) "新增项目" else "新增校情") }
                        MochiButton(
                            onClick = pick,
                            style = MochiButtonStyle.Tonal,
                            minHeight = 38.dp,
                            enabled = !lib.busy,
                        ) { Text(if (lib.importing) "导入中…" else "导入 JSON 文件") }
                        MochiButton(
                            onClick = openBeacon,
                            style = MochiButtonStyle.Tonal,
                            minHeight = 38.dp,
                        ) { Text("让 Beacon 联网获取") }
                    }
                    Text(
                        "与 AI 工具共用 CatalogGateway 校验和索引写入；手动修改立即写库并同步界面。删除请点垃圾桶后再点「确认删除」。",
                        style = styles.footnote,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            if (tab == 0) {
                val shown = filteredPrograms.take(120)
                if (shown.isEmpty()) {
                    item("emptyPrograms") {
                        MochiEmptyState(
                            if (lib.programs.isEmpty()) "数据库暂无招生项目" else "没有匹配的招生项目",
                            message = "可手动新增项目、导入 JSON 文件，或让 Beacon 联网查询并经审批写入。",
                            action = { MochiButton({ programEdit = ProgramEditRequest(null) }) { Text("新增项目") } },
                        )
                    }
                } else {
                    mochiListSection(
                        "programs",
                        "招生项目 · 显示 ${shown.size} / ${filteredPrograms.size}（共 ${lib.programs.size} 项）",
                        footer = if (filteredPrograms.size > shown.size) "结果较多，请输入更具体的专业名或代码缩小范围。" else null,
                    ) {
                        rows(shown, key = { it.id }) { p ->
                            val confirming = confirmProgramId == p.id
                            MochiListRow(
                                "${p.code} ${p.name}",
                                subtitle = "${p.school} · ${p.college} · ${p.year} · ${p.degree}/${p.mode} · 统考 ${p.plan?.toString() ?: "未单列"}",
                                onClick = if (confirming) null else ({ programEdit = ProgramEditRequest(p.id) }),
                                trailing = {
                                    if (confirming) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            MochiButton(
                                                onClick = {
                                                    scope.launch {
                                                        val ok = runCatching { lib.db.gateway.deleteProgram(p.id) }.getOrDefault(false)
                                                        if (ok) {
                                                            if (p.id in lib.saved) lib.setSaved(p.id, false)
                                                            lib.toast.show("已删除招生项目")
                                                        } else lib.toast.show("删除失败：记录已不存在")
                                                        confirmProgramId = null
                                                    }
                                                },
                                                style = MochiButtonStyle.Tonal,
                                                minHeight = 32.dp,
                                            ) { Text("确认删除", color = colors.error, style = styles.footnote) }
                                            MochiButton(
                                                onClick = { confirmProgramId = null },
                                                style = MochiButtonStyle.Text,
                                                minHeight = 32.dp,
                                            ) { Text("取消", style = styles.footnote) }
                                        }
                                    } else {
                                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                            MochiIconButton({ programEdit = ProgramEditRequest(p.id) }, size = 36.dp, style = MochiButtonStyle.Text) {
                                                MochiIonicon("create-outline", tint = colors.primary, size = 19.dp)
                                            }
                                            MochiIconButton({ confirmProgramId = p.id }, size = 36.dp, style = MochiButtonStyle.Text) {
                                                MochiIonicon("trash-outline", tint = colors.error, size = 19.dp)
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            } else {
                val shown = filteredSchools.take(120)
                if (shown.isEmpty()) {
                    item("emptySchools") {
                        MochiEmptyState(
                            "没有匹配的校情记录",
                            message = "校情记录保存在数据库 SchoolProfile 表，控制院校详情的官网、校徽、城市、层次和学科展示。",
                            action = { MochiButton({ schoolEdit = SchoolEditRequest(null) }) { Text("新增校情") } },
                        )
                    }
                } else {
                    mochiListSection(
                        "profiles",
                        "院校校情 · 显示 ${shown.size} / ${filteredSchools.size}（SchoolProfile 共 ${lib.schoolProfiles.size} 条）",
                        footer = "删除校情只移除 SchoolProfile 记录，不删除招生项目；若该校仍有招生项目，下次启动会生成默认空校情。",
                    ) {
                        rows(shown, key = { it.school }) { s ->
                            val confirming = confirmSchool == s.school
                            MochiListRow(
                                s.school,
                                subtitle = listOf(s.city, s.owner, s.tier, s.website.ifBlank { "官网未设置" }).filter { it.isNotBlank() }.joinToString(" · "),
                                onClick = if (confirming) null else ({ schoolEdit = SchoolEditRequest(s.school) }),
                                trailing = {
                                    if (confirming) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            MochiButton(
                                                onClick = {
                                                    scope.launch {
                                                        val ok = runCatching { lib.db.gateway.deleteSchoolProfile(s.school) }.getOrDefault(false)
                                                        lib.toast.show(if (ok) "已删除校情记录：${s.school}" else "删除失败：记录已不存在")
                                                        confirmSchool = null
                                                    }
                                                },
                                                style = MochiButtonStyle.Tonal,
                                                minHeight = 32.dp,
                                            ) { Text("确认删除", color = colors.error, style = styles.footnote) }
                                            MochiButton(
                                                onClick = { confirmSchool = null },
                                                style = MochiButtonStyle.Text,
                                                minHeight = 32.dp,
                                            ) { Text("取消", style = styles.footnote) }
                                        }
                                    } else {
                                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                            MochiIconButton({ schoolEdit = SchoolEditRequest(s.school) }, size = 36.dp, style = MochiButtonStyle.Text) {
                                                MochiIonicon("create-outline", tint = colors.primary, size = 19.dp)
                                            }
                                            MochiIconButton({ confirmSchool = s.school }, size = 36.dp, style = MochiButtonStyle.Text) {
                                                MochiIonicon("trash-outline", tint = colors.error, size = 19.dp)
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    programEdit?.let { request ->
        SidePanelOverlay(open = true, onClose = { programEdit = null }) { panelModifier ->
            ProgramEditorPanel(
                lib = lib,
                request = request,
                modifier = panelModifier,
                onClose = { programEdit = null },
            )
        }
    }
    schoolEdit?.let { request ->
        SidePanelOverlay(open = true, onClose = { schoolEdit = null }) { panelModifier ->
            SchoolProfileEditorPanel(
                lib = lib,
                request = request,
                modifier = panelModifier,
                onClose = { schoolEdit = null },
            )
        }
    }
}

@Composable
private fun FormField(label: String, value: String, onChange: (String) -> Unit, hint: String = "", enabled: Boolean = true) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = styles.subhead.copy(fontWeight = FontWeight.Medium), color = colors.onSurfaceVariant)
        MochiTextField(
            value,
            onChange,
            Modifier.fillMaxWidth(),
            placeholder = hint,
            enabled = enabled,
            singleLine = true,
            maxLines = 1,
            clearButton = false,
        )
    }
}

@Composable
private fun ProgramEditorPanel(
    lib: Library,
    request: ProgramEditRequest,
    modifier: Modifier,
    onClose: () -> Unit,
) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val scope = rememberCoroutineScope()
    val isNew = request.originalId == null
    var jsonText by remember(request.originalId) { mutableStateOf(if (isNew) newProgramJson() else "") }
    var loaded by remember(request.originalId) { mutableStateOf(isNew) }
    var originalEntry by remember(request.originalId) { mutableStateOf<Entry?>(null) }
    var jsonMode by rememberSaveable(request.originalId) { mutableStateOf(false) }
    var error by remember(request.originalId) { mutableStateOf<String?>(null) }
    var saving by remember(request.originalId) { mutableStateOf(false) }

    LaunchedEffect(request.originalId) {
        val id = request.originalId ?: return@LaunchedEffect
        val row = withContext(Dispatchers.IO) { lib.db.entries().get(id) }
        if (row != null) {
            originalEntry = row
            jsonText = row.json
        } else error = "未找到原记录：$id"
        loaded = true
    }

    fun setField(key: String, value: Any?) {
        jsonText = withJsonField(jsonText, key, value)
        error = null
    }

    fun save() {
        if (saving) return
        scope.launch {
            saving = true
            error = null
            try {
                val saved = lib.db.gateway.saveProgram(request.originalId, jsonText, originalEntry)
                lib.toast.show("已保存招生项目：${saved.id}")
                onClose()
            } catch (e: Exception) {
                error = e.message ?: "字段校验未通过"
            } finally {
                saving = false
            }
        }
    }

    SidePanelFrame(
        title = if (isNew) "新增招生项目" else "编辑招生项目",
        onClose = onClose,
        closeNavId = "closeProgramEditor",
        modifier = modifier,
        actions = {
            if (loaded) MochiBarButton(if (saving) "保存中…" else "保存", { save() }, enabled = !saving)
        },
    ) {
        if (!loaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("正在读取项目…", color = colors.onSurfaceVariant) }
            return@SidePanelFrame
        }
        val obj = remember(jsonText) { runCatching { JSONObject(jsonText) }.getOrNull() }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MochiChip("表单编辑", !jsonMode, { jsonMode = false })
                MochiChip("完整 JSON", jsonMode, { jsonMode = true })
            }
            if (obj == null && !jsonMode) {
                Text("JSON 格式有误，请先切到「完整 JSON」修正语法后再使用表单。", style = styles.footnote, color = colors.error)
            }
            if (!jsonMode && obj != null) {
                FormField("学校全名 *", jsonField(obj, "school"), { setField("school", it) }, "如：上海交通大学")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) { FormField("省份/地区 *", jsonField(obj, "area"), { setField("area", it) }, "如：上海") }
                    Box(Modifier.weight(1f)) {
                        FormField("年份 *", jsonField(obj, "year"), { setField("year", it.toIntOrNull() ?: it) }, "2027")
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) { FormField("院系代码 *", jsonField(obj, "dept"), { setField("dept", it) }, "如：030") }
                    Box(Modifier.weight(2f)) { FormField("院系名称 *", jsonField(obj, "college"), { setField("college", it) }, "学院全名") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) { FormField("专业代码（6位）*", jsonField(obj, "code"), { setField("code", it.trim()) }, "085400") }
                    Box(Modifier.weight(2f)) { FormField("专业名称 *", jsonField(obj, "name"), { setField("name", it) }, "如：电子信息") }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("学位类型 *", style = styles.subhead, color = colors.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("专硕", "学硕").forEach { MochiChip(it, jsonField(obj, "degree") == it, { setField("degree", it) }) }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("学习方式 *（变更年份/学校/院系/代码/学习方式会生成新项目 ID 并替换原记录）", style = styles.footnote, color = colors.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("全日制", "非全日制").forEach { MochiChip(it, jsonField(obj, "mode") == it, { setField("mode", it) }) }
                    }
                }
                Text("招生计划（至少填一项）", style = styles.subhead.copy(fontWeight = FontWeight.Medium), color = colors.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { FormField("统考计划", jsonField(obj, "plan"), { v -> setField("plan", if (v.isBlank()) null else v.toIntOrNull() ?: v) }, "整数") }
                    Box(Modifier.weight(1f)) { FormField("含推免总计划", jsonField(obj, "totalPlan"), { v -> setField("totalPlan", if (v.isBlank()) null else v.toIntOrNull() ?: v) }, "可空") }
                    Box(Modifier.weight(1f)) { FormField("推免人数", jsonField(obj, "recommendedPlan"), { v -> setField("recommendedPlan", if (v.isBlank()) null else v.toIntOrNull() ?: v) }, "可空") }
                }
                FormField("口径说明", jsonField(obj, "planNote"), { setField("planNote", it) }, "选填，如：院系共享名额")
                FormField("专业目录链接（https）*", jsonField(obj, "catalogUrl"), { setField("catalogUrl", it.trim()) }, "https://...")
                FormField("招生计划链接（https）*", jsonField(obj, "planUrl"), { setField("planUrl", it.trim()) }, "https://...")
                Text(
                    "研究方向 ${obj.optJSONArray("tracks")?.length() ?: 0} 个、复试线 ${obj.optJSONArray("lines")?.length() ?: 0} 条、录取统计 ${obj.optJSONArray("admissions")?.length() ?: 0} 条；切到「完整 JSON」可编辑 tracks / lines / admissions。",
                    style = styles.footnote,
                    color = colors.onSurfaceVariant,
                )
            } else {
                MochiTextField(
                    jsonText,
                    { jsonText = it; error = null },
                    Modifier.fillMaxWidth().heightIn(min = 380.dp),
                    placeholder = "{ ... }",
                    singleLine = false,
                    maxLines = 40,
                    clearButton = false,
                    textStyle = styles.footnote.copy(fontFamily = FontFamily.Monospace),
                )
            }
            if (error != null) {
                Text(error.orEmpty(), style = styles.footnote, color = colors.error)
            }
            MochiButton(
                onClick = { save() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !saving,
            ) { Text(if (saving) "保存中…" else "保存并写入数据库") }
            Text(
                "校验规则与 AI prepare_program / 本地接口完全一致：使用 CatalogGateway 校验字段后写库并同步 Offering / StudyTrack 索引。",
                style = styles.footnote,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SchoolProfileEditorPanel(
    lib: Library,
    request: SchoolEditRequest,
    modifier: Modifier,
    onClose: () -> Unit,
) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val scope = rememberCoroutineScope()
    val isNew = request.originalSchool == null
    var school by remember(request.originalSchool) { mutableStateOf(request.originalSchool.orEmpty()) }
    var area by remember(request.originalSchool) { mutableStateOf("") }
    var city by remember(request.originalSchool) { mutableStateOf("") }
    var owner by remember(request.originalSchool) { mutableStateOf("") }
    var tier by remember(request.originalSchool) { mutableStateOf("") }
    var subjects by remember(request.originalSchool) { mutableStateOf("") }
    var identifier by remember(request.originalSchool) { mutableStateOf("") }
    var website by remember(request.originalSchool) { mutableStateOf("") }
    var logo by remember(request.originalSchool) { mutableStateOf("") }
    var loaded by remember(request.originalSchool) { mutableStateOf(isNew) }
    var error by remember(request.originalSchool) { mutableStateOf<String?>(null) }
    var saving by remember(request.originalSchool) { mutableStateOf(false) }

    LaunchedEffect(request.originalSchool) {
        val name = request.originalSchool ?: return@LaunchedEffect
        val row = withContext(Dispatchers.IO) { lib.db.schoolProfiles().get(name) }
        if (row != null) {
            area = row.area; city = row.city; owner = row.owner; tier = row.tier
            subjects = row.subjects; identifier = row.identifier; website = row.website; logo = row.logo
        } else error = "未找到校情记录：$name"
        loaded = true
    }

    fun save() {
        if (saving) return
        scope.launch {
            saving = true
            error = null
            try {
                val saved = lib.db.gateway.saveSchoolProfile(
                    SchoolProfileRow(school.trim(), area.trim(), city.trim(), owner.trim(), tier.trim(),
                        subjects.trim(), identifier.trim(), website.trim(), logo.trim(), System.currentTimeMillis()),
                ) { lib.workspace.fileFor(it) != null }
                lib.toast.show("已保存校情：${saved.school}")
                onClose()
            } catch (e: Exception) {
                error = e.message ?: "校情字段校验未通过"
            } finally {
                saving = false
            }
        }
    }

    SidePanelFrame(
        title = if (isNew) "新增院校校情" else "编辑院校校情",
        onClose = onClose,
        closeNavId = "closeSchoolEditor",
        modifier = modifier,
        actions = {
            if (loaded) MochiBarButton(if (saving) "保存中…" else "保存", { save() }, enabled = !saving)
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "保存后立即写入数据库 SchoolProfile 表，院校详情卡片的官网、校徽、城市、层次与学科随之更新。",
                style = styles.footnote,
                color = colors.onSurfaceVariant,
            )
            FormField("学校全名（主键）*", school, { school = it; error = null }, "如：上海交通大学", enabled = isNew)
            FormField("省 / 直辖市", area, { area = it }, "如：上海")
            FormField("城市", city, { city = it }, "如：上海市")
            FormField("主管部门", owner, { owner = it }, "如：教育部")
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("院校层次", style = styles.subhead, color = colors.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("985", "211", "双非", "其他单位").forEach {
                        MochiChip(it, tier == it, { tier = if (tier == it) "" else it })
                    }
                }
            }
            FormField("双一流学科（顿号分隔）", subjects, { subjects = it }, "数学、物理学、…")
            FormField("学校标识码", identifier, { identifier = it }, "如：4131010248")
            FormField("学校官网网址", website, { website = it.trim() }, "https://www.example.edu.cn")
            FormField("校徽图片链接或空间路径", logo, { logo = it.trim() }, "https://... 或 上海交通大学/xxx.png")
            if (error != null) Text(error.orEmpty(), style = styles.footnote, color = colors.error)
            MochiButton(
                onClick = { save() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !saving,
            ) { Text(if (saving) "保存中…" else "保存校情到数据库") }
        }
    }
}
