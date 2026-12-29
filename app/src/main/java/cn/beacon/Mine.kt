package cn.beacon

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

@Composable
fun Mine(
    lib: Library,
    openFavorites: () -> Unit,
    openDocuments: () -> Unit,
    openManage: () -> Unit,
    openAgent: () -> Unit,
    openOverview: () -> Unit,
    openWorkspace: () -> Unit,
) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    MochiLazyCompactTitleScaffold("我的", contentSpacing = 16.dp) {
        item("stats") {
            MochiListCard {
                Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(
                        "收藏" to lib.saved.size,
                        "对比" to lib.compared.size,
                        "项目" to lib.programs.size,
                    ).forEach { (label, value) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("$value", style = styles.titleLarge.copy(fontWeight = FontWeight.Bold), color = colors.primary)
                            Text(label, style = styles.footnote, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item("study") {
            MochiListSection(header = "学习") {
                MochiListRow(
                    "我的收藏",
                    subtitle = "已收藏的项目和备注",
                    value = "${lib.saved.size} 项",
                    chevron = true,
                    leading = { MochiIonicon("bookmark-outline", tint = colors.primary, size = 20.dp) },
                    onClick = openFavorites,
                )
                MochiListRow(
                    "资料库",
                    subtitle = "本地数据索引与已保存网页原文",
                    chevron = true,
                    leading = { MochiIonicon("folder-open-outline", tint = colors.primary, size = 20.dp) },
                    onClick = openDocuments,
                )
            }
        }
        item("agent") {
            MochiListSection(header = "Beacon", footer = "对话查询本机数据；联网、写入与修改类操作会在对话内弹出审批，需手动确认后执行。") {
                MochiListRow(
                    "智能体对话",
                    subtitle = "查询院校专业、联网获取资料、整理 txt 与修改收藏",
                    chevron = true,
                    leading = { MochiIonicon("sparkles-outline", tint = colors.primary, size = 20.dp) },
                    onClick = openAgent,
                )
            }
        }
        item("data") {
            MochiListSection(header = "数据") {
                MochiListRow(
                    "数据总览",
                    subtitle = "各院校数据收录完备度与丰富指数",
                    chevron = true,
                    leading = { MochiIonicon("bar-chart-outline", tint = colors.primary, size = 20.dp) },
                    onClick = openOverview,
                )
                MochiListRow(
                    "应用空间",
                    subtitle = "AI 中间文件与导入文件",
                    value = "${lib.workspaceFiles.size} 个",
                    chevron = true,
                    leading = { MochiIonicon("folder-outline", tint = colors.primary, size = 20.dp) },
                    onClick = openWorkspace,
                )
                MochiListRow(
                    "数据管理",
                    subtitle = "本地导入与资料库概况",
                    chevron = true,
                    leading = { MochiIonicon("cloud-download-outline", tint = colors.primary, size = 20.dp) },
                    onClick = openManage,
                )
                MochiListRow(
                    "招生项目",
                    subtitle = "${lib.programs.distinctBy { it.school }.size} 所院校",
                    value = "${lib.programs.size} 项",
                )
            }
        }
        item("about") {
            MochiListSection(footer = "Beacon ${BuildConfig.VERSION_NAME} · 仅在你发起 Beacon 提问或联网获取时联网。") {
                MochiListRow("已关注院校", value = "${lib.followed.count { name -> lib.schools.any { it.name == name } }} 所")
            }
        }
    }
}
