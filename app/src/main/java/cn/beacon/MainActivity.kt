package cn.beacon

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import ui.feice.mochi.basic.*
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.navigation.*
import ui.feice.mochi.theme.*
import ui.feice.mochi.utils.mochiEnableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        mochiEnableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = remember(dark) {
                if (dark) darkColorScheme(Color(0xFF2875DE)).copy(primary = Color(0xFF89BFFF))
                else lightColorScheme(Color(0xFF2875DE)).copy(
                    primary = Color(0xFF195BD8), primaryContainer = Color(0xFFDEEBFF),
                    surfaceContainer = Color(0xFFF1F4FA), onSurface = Color(0xFF12213A),
                    onSurfaceVariant = Color(0xFF52627A)
                )
            }
            MochiTheme(colors = colors, materials = mochiGlassMaterials()) {
                ProvideMochiOverscroll { Beacon() }
            }
        }
    }
}

class Library(private val context: Context, val toast: MochiToastState) {
    private val prefs = context.getSharedPreferences("choices", Context.MODE_PRIVATE)
    var saved by mutableStateOf(prefs.getStringSet("saved", emptySet()).orEmpty())
    var compared by mutableStateOf(prefs.getStringSet("compare", emptySet()).orEmpty())
    var programs by mutableStateOf(emptyList<Program>())
    var schools by mutableStateOf(emptyList<School>())
    var followed by mutableStateOf(prefs.getStringSet("schools", emptySet()).orEmpty())
    fun follow(name: String) {
        followed = if (name in followed) followed - name else followed + name
        prefs.edit().putStringSet("schools", followed).apply()
    }
    var loading by mutableStateOf(true)
    var importing by mutableStateOf(false)
    var error by mutableStateOf(false)
    val db = Catalog.open(context)
    var records by mutableStateOf<Map<String, UpdateRecord>>(emptyMap())
    var activeUpdate by mutableStateOf<String?>(null)
    val busy get() = loading || importing || activeUpdate != null
    fun update(key: String) {
        if (!busy) db.updater.start(context, key)
    }
    fun toggle(p: Program, favorite: Boolean) {
        val current = if (favorite) saved else compared
        if (!favorite && p.id !in current && current.size >= 4) {
            toast.show("最多对比 4 个项目，请先移除一个")
            return
        }
        val next = if (p.id in current) current - p.id else current + p.id
        if (favorite) saved = next else compared = next
        prefs.edit().putStringSet(if (favorite) "saved" else "compare", next).apply()
        val label = if (favorite) "收藏" else "对比"
        toast.show(if (p.id in next) "已加入$label" else "已从${label}移除")
    }
    fun note(id: String) = prefs.getString("note:$id", "").orEmpty()
    fun writeNote(id: String, value: String) = prefs.edit().putString("note:$id", value).apply()
    fun open(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { toast.show("无法打开链接，请检查浏览器") }
    }
}

@Composable
private fun Beacon() {
    val context = LocalContext.current
    val toast = rememberMochiToastState()
    val library = remember { Library(context, toast) }
    val scope = rememberCoroutineScope()
    val nav = rememberMochiNavigator("home")
    val tabs = rememberMochiTabScaffoldState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !library.busy) scope.launch {
            library.importing = true
            try {
                val count = library.db.import(context, uri)
                toast.show("已更新 $count 个项目")
            } catch (e: Exception) {
                toast.show("导入失败，请检查 Beacon 数据包")
            } finally {
                library.importing = false
            }
        }
    }
    LaunchedEffect(library) {
        library.db.updater.active.collect { library.activeUpdate = it }
    }
    LaunchedEffect(library) {
        library.db.updates().observe().collect { rows -> library.records = rows.associateBy { it.source } }
    }
    LaunchedEffect(Unit) {
        try {
            val db = library.db
            val directory = withContext(Dispatchers.IO) { readSchools(context) }
            val names = directory.map { it.name }.toSet()
            library.schools = directory
            withContext(Dispatchers.IO) {
                if (db.entries().count() == 0) db.load(context.assets.open("sjtu.json"))
                db.seedRegional(context)
            }
            val history = withContext(Dispatchers.IO) { readHistory(context) }
            db.entries().observe().map { rows ->
                db.decode(rows).map { program -> program.withHistory(history) }
            }.flowOn(Dispatchers.Default).collect { programs ->
                library.schools = directory + programs.distinctBy { it.school }
                    .filterNot { it.school in names }
                    .map { School(it.school, it.area, "", "", "本地导入", "", "", "") }
                library.programs = programs
                library.loading = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("Beacon", "Catalog", e)
            library.error = true
            library.loading = false
        }
    }
    val items = remember(library.compared.size) {
        persistentListOf(
            MochiTabItem("院校") { MochiIonicon("school-outline", tint = it) },
            MochiTabItem("专业") { MochiIonicon("search-outline", tint = it) },
            MochiTabItem("对比", badge = library.compared.size.takeIf { it > 0 }?.toString()) {
                MochiIonicon("stats-chart-outline", tint = it)
            },
            MochiTabItem("收藏") { MochiIonicon("bookmark-outline", tint = it) },
            MochiTabItem("资料") { MochiIonicon("folder-open-outline", tint = it) }
        )
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 780.dp
        val show: (Program) -> Unit = { nav.push(it.id) }
        MochiNavHost(nav, Modifier.fillMaxSize()) { route ->
            if (route == "home") {
                MochiTabScaffold(items, state = tabs, swipeBetweenTabs = false, collapseOnScroll = false) { index ->
                    when (index) {
                        0 -> Schools(library, wide, { nav.push("school:" + it.name) }, show)
                        1, 3 -> Browse(library, wide, index == 3, show) { tabs.select(1) }
                        2 -> Compare(library, show) { tabs.select(1) }
                        4 -> Documents(library) { picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                    }
                }
            } else if (route.startsWith("school:")) {
                library.schools.find { it.name == route.removePrefix("school:") }?.let {
                    SchoolProfile(library, it, true, show)
                }
            } else {
                library.programs.find { it.id == route }?.let { Detail(library, it, back = true) }
            }
        }
        MochiToastHost(toast)
    }
}
