package cn.beacon

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONArray
import ui.feice.mochi.basic.*
import ui.feice.mochi.effect.content.MochiBlurText
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.theme.MochiTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Notice(val title: String, val date: String, val url: String)

fun UpdateRecord.savedNotices(): List<Notice> {
    val original = SimpleDateFormat("EEE MMM dd HH:mm:ss z yyyy", Locale.US)
    val compact = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
    return JSONArray(notices).objects().map { item ->
        val raw = item.getString("date")
        val date = runCatching { compact.format(original.parse(raw)!!) }.getOrDefault(raw)
        Notice(item.getString("title"), date, item.getString("url"))
    }.distinctBy { it.url }
}

private fun localTime(time: Long) = SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(time))

@Composable
fun UpdatePanel(lib: Library, school: School? = null, cutoff: CutoffSource? = null) {
    val key = cutoff?.url ?: school?.url ?: CATALOG_URL
    val record = lib.records[key]
    val running = lib.activeUpdate == key
    val next = record?.next ?: 0L
    var waiting by remember(next) { mutableStateOf(next > System.currentTimeMillis()) }
    // Only unlock the button. A new download always requires another tap.
    LaunchedEffect(next) {
        delay((next - System.currentTimeMillis()).coerceAtLeast(0L))
        waiting = false
    }
    val styles = MochiTheme.textStyles
    val colors = MochiTheme.colorScheme
    val title = if (cutoff != null) "${cutoff.school} 2026 年专业复试线"
        else if (school == null) "上海交通大学 2027 年全日制统考" else "研招网院校公告"
    val detail = if (cutoff != null) "读取官网一页，核对并保存专业复试线。2027 目录和计划为本机快照。"
        else if (school == null) "读取专业目录和招生计划两页，核对专业、方向、科目和人数。"
        else "只读取本校公告首页，保存标题、日期和链接。"
    MochiListCard {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ChartTitle(title, "cloud-download-outline")
            Text(detail + "仅手动联网，同一来源成功后间隔 30 分钟。", color = colors.onSurfaceVariant, style = styles.subhead)
            if (record != null && record.checked > 0) {
                Text("上次成功检查   ${localTime(record.checked)}", style = styles.footnote)
            }
            if (running || record != null) {
                MochiBlurText(if (running) "正在获取并校验官网数据…" else record?.message.orEmpty(),
                    color = colors.primary, style = styles.subhead)
            }
            MochiButton({ lib.update(key) }, enabled = !lib.busy && !waiting,
                modifier = Modifier.fillMaxWidth(), style = MochiButtonStyle.ProminentGlass) {
                MochiIonicon("refresh-outline", size = 19.dp)
                Spacer(Modifier.width(7.dp))
                Text(when {
                    running -> "正在更新"
                    waiting -> "${localTime(next)} 后可更新"
                    cutoff != null -> "更新专业复试线"
                    school != null -> "更新本校公告"
                    else -> "更新招生数据"
                })
            }
        }
    }
}
