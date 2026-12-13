package cn.beacon

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

private const val MINUTE = 60_000L
private const val INTERVAL = 30 * MINUTE
private const val MAX_BYTES = 2 * 1024 * 1024

private class HttpFailure(val status: Int, val retryAt: Long) : IOException()

private fun fetchPage(url: String): Document {
    val target = URL(url)
    require(target.protocol == "https" && (target.host in setOf("yzb.sjtu.edu.cn", "yz.chsi.com.cn") ||
        CutoffSource.entries.any { it.url == url }))
    val connection = target.openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.useCaches = false
        connection.instanceFollowRedirects = false
        // CHSI's mobile landing page omits the school-specific bulletin table.
        connection.setRequestProperty("User-Agent", "Beacon/0.3 (manual admissions check)")
        val status = connection.responseCode
        if (status != 200) {
            val seconds = connection.getHeaderField("Retry-After")?.toLongOrNull()
            val retryAt = if (seconds == null) connection.getHeaderFieldDate("Retry-After", 0)
                else System.currentTimeMillis() + seconds.coerceIn(0, Int.MAX_VALUE.toLong()) * 1000
            throw HttpFailure(status, retryAt)
        }
        require(connection.contentLengthLong <= MAX_BYTES)
        val bytes = connection.inputStream.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= MAX_BYTES)
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        val text = bytes.toString(Charsets.UTF_8)
        require('\uFFFD' !in text)
        return Jsoup.parse(text, url)
    } finally {
        connection.disconnect()
    }
}

// A foreground button starts one bounded operation. Rotation can reattach to its state.
class ManualUpdater(private val db: Catalog) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val current = MutableStateFlow<String?>(null)
    val active = current.asStateFlow()

    fun start(context: Context, key: String) {
        if (!current.compareAndSet(null, key)) return
        val app = context.applicationContext
        scope.launch {
            try {
                checkSource(app, key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Beacon", "Cannot persist update state", e)
            } finally {
                current.value = null
            }
        }
    }

    private suspend fun checkSource(context: Context, key: String) {
        val dao = db.updates()
        val old = dao.get(key) ?: UpdateRecord(key)
        val now = System.currentTimeMillis()
        val host = URL(key).host
        val hostLimit = dao.get(host)?.next ?: 0
        if (old.next > now) return
        if (hostLimit > now) {
            dao.put(old.copy(message = "访问间隔保护中", next = hostLimit))
            return
        }
        val network = context.getSystemService(ConnectivityManager::class.java)
        if (network.activeNetwork == null) {
            dao.put(old.copy(message = "设备离线，请连网后再试"))
            return
        }
        // Reserve the slot before sending a request so relaunches cannot trigger a burst.
        dao.put(UpdateRecord(host, next = now + 10_000))
        dao.put(old.copy(next = now + MINUTE, message = "上次更新未完成"))
        try {
            val cutoff = CutoffSource.entries.find { it.url == key }
            if (cutoff != null) {
                val page = fetchPage(key)
                db.runInTransaction { dao.put(old.success(cutoff.refresh(db, page))) }
            } else if (key == CATALOG_URL) {
                val directory = fetchPage(CATALOG_URL)
                delay(1800)
                val programs = parsePrograms(directory, fetchPage(PLAN_URL))
                db.runInTransaction {
                    val result = db.mergePrograms(programs)
                    dao.put(old.success(result))
                }
            } else {
                val notices = parseNotices(fetchPage(key), key)
                val count = JSONArray(notices).length()
                val message = if (count == 0) "公告首页暂无信息" else "已保存 $count 条公告索引"
                dao.put(old.success(message).copy(notices = notices))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w("Beacon", "Manual update failed for $host", e)
            val message = when (e) {
                is HttpFailure -> "官网返回 ${e.status}，请稍后再试"
                is IOException -> "无法连接官网，请检查网络"
                else -> "网页数据未通过校验"
            }
            val next = System.currentTimeMillis() + MINUTE
            val retryAt = if (e is HttpFailure) {
                val wait = if (e.status == 429 || e.status == 403) INTERVAL else MINUTE
                maxOf(e.retryAt, System.currentTimeMillis() + wait).also {
                    dao.put(UpdateRecord(host, next = it))
                }
            } else next
            dao.put(old.copy(message = "$message，已保留本地数据", next = retryAt))
        }
    }

    private fun UpdateRecord.success(result: String): UpdateRecord {
        val now = System.currentTimeMillis()
        return copy(checked = now, next = now + INTERVAL, message = result)
    }
}
