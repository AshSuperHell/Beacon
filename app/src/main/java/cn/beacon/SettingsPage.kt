package cn.beacon

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import androidx.compose.ui.platform.LocalContext
import android.content.ClipData
import android.content.ClipboardManager
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

@Composable
fun SettingsPage(lib: Library) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val scope = rememberCoroutineScope()
    val themeModes = remember { persistentListOf("跟随系统", "浅色", "深色") }
    val accents = remember { BeaconAccent.entries.map { it.label }.toImmutableList() }
    val themeIndex = when (lib.themeMode) {
        "light" -> 1
        "dark" -> 2
        else -> 0
    }
    val accentIndex = BeaconAccent.entries.indexOf(BeaconAccent.from(lib.accentColor))
    var key by rememberSaveable(lib.apiKey) { mutableStateOf(lib.apiKey) }
    var baseUrl by rememberSaveable(lib.apiBaseUrl) { mutableStateOf(lib.apiBaseUrl) }
    var models by remember { mutableStateOf(lib.modelOptions) }
    var modelLoading by remember { mutableStateOf(true) }
    var modelError by remember { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable {
        mutableStateOf(lib.modelChoice.ifBlank { AiModels.defaultChoice(lib.modelOptions) })
    }
    val modelLabels = remember(models) { models.map { it.label }.toImmutableList() }
    val selectedIndex = models.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val searchLabels = remember { persistentListOf("360 搜索（免密钥，默认）", "Bing 国际版（免密钥）", "Tavily Search API", "Jina Search API") }
    val searchIds = remember { listOf(WebSearch.SO360, WebSearch.BING, WebSearch.TAVILY, WebSearch.JINA) }
    var searchProviderId by rememberSaveable(lib.searchProvider) { mutableStateOf(lib.searchProvider) }
    var searchKey by rememberSaveable(lib.searchApiKey) { mutableStateOf(lib.searchApiKey) }
    val searchIndex = searchIds.indexOf(searchProviderId).coerceAtLeast(0)

    suspend fun loadModels(keyText: String, baseText: String) {
        if (keyText.isBlank()) {
            modelError = "请先填写 API 密钥"
            modelLoading = false
            return
        }
        modelLoading = true
        modelError = null
        lib.fetchModels(keyText, baseText)
            .onSuccess { list ->
                val saved = keyText.trim() == lib.apiKey && baseText.trim() == lib.apiBaseUrl
                models = list
                val current = list.firstOrNull { it.id == lib.modelChoice }?.id
                    ?: list.firstOrNull { it.id == selectedId }?.id
                    ?: AiModels.defaultChoice(list)
                selectedId = current
                if (saved) {
                    lib.setModels(list)
                    if (current != lib.modelChoice) lib.setModel(current)
                }
            }
            .onFailure { modelError = it.message ?: "读取模型列表失败" }
        modelLoading = false
    }

    LaunchedEffect(Unit) { loadModels(key, baseUrl) }

    Box(Modifier.fillMaxSize()) {
    MochiLazyCompactTitleScaffold("设置", contentSpacing = 16.dp) {
        item("theme") {
            MochiListSection(header = "外观", footer = "外观修改立即生效。") {
                MochiListPickerRow(
                    "外观模式",
                    themeModes,
                    themeIndex,
                    onSelect = { lib.applyThemeMode(listOf("system", "light", "dark")[it]) },
                    leading = { MochiIonicon("contrast-outline", tint = colors.primary, size = 20.dp) },
                )
                MochiListPickerRow(
                    "主题色",
                    accents,
                    accentIndex,
                    onSelect = { lib.applyAccent(BeaconAccent.entries[it].key) },
                    leading = { MochiIonicon("color-palette-outline", tint = colors.primary, size = 20.dp) },
                )
                MochiListRow(
                    "液态玻璃",
                    subtitle = "顶部栏、标签栏与控件使用半透明玻璃材质",
                    leading = { MochiIonicon("water-outline", tint = colors.primary, size = 20.dp) },
                    trailing = { MochiSwitch(lib.glassEnabled, { lib.applyGlass(it) }) },
                )
            }
        }
        item("ai") {
            MochiListSection(
                header = "DeepSeek 模型",
                footer = "密钥和接口地址只保存在本机；模型列表每次进入设置时从接口实时读取，保存后下一轮对话生效。",
            ) {
                when {
                    models.isNotEmpty() -> {
                        MochiListPickerRow(
                            "模型",
                            modelLabels,
                            selectedIndex,
                            onSelect = { selectedId = models[it].id },
                            leading = { MochiIonicon("hardware-chip-outline", tint = colors.primary, size = 20.dp) },
                        )
                        if (modelError != null) {
                            MochiListRow(
                                "刷新模型列表",
                                subtitle = "上次刷新失败：$modelError",
                                leading = { MochiIonicon("refresh-outline", tint = colors.primary, size = 20.dp) },
                                trailing = {
                                    MochiButton(
                                        { scope.launch { loadModels(key, baseUrl) } },
                                        enabled = !modelLoading,
                                        style = MochiButtonStyle.Text,
                                        minHeight = 36.dp,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    ) { Text(if (modelLoading) "读取中" else "重试") }
                                },
                            )
                        }
                    }
                    modelLoading -> MochiListRow(
                        "模型",
                        subtitle = "正在从接口读取可用模型…",
                        leading = { MochiIonicon("hardware-chip-outline", tint = colors.primary, size = 20.dp) },
                    )
                    else -> MochiListRow(
                        "模型",
                        subtitle = modelError ?: "还没有读取到模型",
                        leading = { MochiIonicon("hardware-chip-outline", tint = colors.primary, size = 20.dp) },
                        trailing = {
                            MochiButton(
                                { scope.launch { loadModels(key, baseUrl) } },
                                enabled = !modelLoading,
                                style = MochiButtonStyle.Text,
                                minHeight = 36.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) { Text("重试") }
                        },
                    )
                }
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = MochiListDefaults.RowPadding, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("API 密钥", style = styles.subhead, color = colors.onSurfaceVariant)
                    MochiTextField(
                        key,
                        { key = it },
                        Modifier.fillMaxWidth(),
                        placeholder = "sk-...",
                        secure = true,
                    )
                    Text("接口地址", style = styles.subhead, color = colors.onSurfaceVariant)
                    MochiTextField(
                        baseUrl,
                        { baseUrl = it },
                        Modifier.fillMaxWidth(),
                        placeholder = "https://api.deepseek.com",
                    )
                    MochiButton(
                        {
                            lib.saveAi(key, baseUrl, selectedId.ifBlank { lib.modelChoice })
                            lib.toast.show("已保存，下一轮对话生效")
                            scope.launch { loadModels(key, baseUrl) }
                        },
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        enabled = key.isNotBlank(),
                        style = MochiButtonStyle.ProminentGlass,
                    ) {
                        Text("保存模型配置")
                    }
                }
            }
        }
        item("search") {
            MochiListSection(
                header = "搜索引擎",
                footer = "联网搜索、抓取网页和下载源文件不需要审批；写入招生目录（prepare_program）或院校校情（save_school_profile）时需要审批。",
            ) {
                MochiListPickerRow(
                    "搜索源",
                    searchLabels,
                    searchIndex,
                    onSelect = { searchProviderId = searchIds[it] },
                    leading = { MochiIonicon("globe-outline", tint = colors.primary, size = 20.dp) },
                )
                if (searchProviderId == WebSearch.TAVILY || searchProviderId == WebSearch.JINA) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = MochiListDefaults.RowPadding, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("搜索 API Key", style = styles.subhead, color = colors.onSurfaceVariant)
                        MochiTextField(
                            searchKey,
                            { searchKey = it },
                            Modifier.fillMaxWidth(),
                            placeholder = if (searchProviderId == WebSearch.TAVILY) "tvly-..." else "jina_...",
                            secure = true,
                        )
                    }
                }
                MochiListRow(
                    "保存搜索源配置",
                    subtitle = "当前：${searchLabels[searchIndex]}",
                    onClick = {
                        lib.saveSearch(searchProviderId, searchKey)
                        lib.toast.show("已保存搜索源设置，立即生效")
                    },
                    chevron = true,
                )
            }
        }
        item("localApi") {
            val context = LocalContext.current
            MochiListSection(
                header = "本地控制接口（MCP / ADB）",
                footer = "仅监听本机 127.0.0.1:${lib.localApiPort}，用 adb forward tcp:${lib.localApiPort} tcp:${lib.localApiPort} 转发后从电脑访问；支持 REST 与 MCP（/mcp）。令牌请妥善保管。",
            ) {
                MochiListRow(
                    "启用本地接口",
                    subtitle = lib.localApiStatus,
                    leading = { MochiIonicon("link-outline", tint = colors.primary, size = 20.dp) },
                    trailing = { MochiSwitch(lib.localApiEnabled, { lib.applyLocalApi(it) }) },
                )
                MochiListRow(
                    "MCP 地址",
                    subtitle = "http://127.0.0.1:${lib.localApiPort}/mcp",
                    value = "Bearer 令牌认证",
                )
                MochiListRow(
                    "访问令牌",
                    subtitle = lib.localApiToken,
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            MochiButton(
                                {
                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                    cm.setPrimaryClip(ClipData.newPlainText("Beacon API Token", lib.localApiToken))
                                    lib.toast.show("已复制访问令牌")
                                },
                                style = MochiButtonStyle.Text,
                                minHeight = 36.dp,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) { Text("复制") }
                            MochiButton(
                                { lib.resetLocalApiToken(); lib.toast.show("已重置访问令牌") },
                                style = MochiButtonStyle.Text,
                                minHeight = 36.dp,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) { Text("重置") }
                        }
                    },
                )
            }
        }
    }
    }
}
