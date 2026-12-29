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
    }
}
