package cn.beacon

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

data class SearchHit(val title: String, val url: String, val snippet: String)

object WebSearch {
    const val SO360 = "so360"
    const val BING = "bing"
    const val TAVILY = "tavily"
    const val JINA = "jina"

    fun isValidProvider(value: String): Boolean = value in setOf(SO360, BING, TAVILY, JINA)

    suspend fun search(
        query: String,
        limit: Int,
        provider: String,
        apiKey: String,
        site: String = "",
        fileType: String = "",
    ): List<SearchHit> = withContext(Dispatchers.IO) {
        val q = query.trim()
        require(q.isNotEmpty()) { "搜索关键词不能为空" }
        val cleanSite = site.trim().lowercase()
        require(cleanSite.isEmpty() || cleanSite.matches(Regex("[a-z0-9.-]+"))) { "site 只能是域名，例如 sjtu.edu.cn" }
        val cleanType = fileType.trim().lowercase()
        require(cleanType.isEmpty() || cleanType.matches(Regex("[a-z0-9]{2,6}"))) { "filetype 只能是文件后缀，例如 pdf、xlsx" }
        val fullQuery = buildString {
            append(q)
            if (cleanSite.isNotEmpty() && provider != BING) append(" site:").append(cleanSite)
            if (cleanType.isNotEmpty()) {
                if (provider == TAVILY || provider == JINA) append(" filetype:").append(cleanType)
                else append(' ').append(cleanType)
            }
        }
        val count = limit.coerceIn(1, 15)
        val hits = when (provider) {
            SO360 -> searchSo360(fullQuery, count.coerceAtLeast(12))
            BING -> searchBing(fullQuery, (count * 3).coerceAtMost(20))
            TAVILY -> searchTavily(fullQuery, count, apiKey)
            JINA -> searchJina(fullQuery, count, apiKey)
            else -> throw IllegalArgumentException("未知搜索源：$provider")
        }
        val siteFiltered = hits.filter { hit ->
            val host = runCatching { URI(hit.url).host.orEmpty().lowercase() }.getOrDefault("")
            cleanSite.isEmpty() || host == cleanSite || host.endsWith(".$cleanSite")
        }.distinctBy { it.url }
        val filtered = if (cleanType.isEmpty()) siteFiltered
        else siteFiltered.sortedByDescending { hit ->
            val path = runCatching { URI(hit.url).path.orEmpty().lowercase() }.getOrDefault("")
            when {
                path.endsWith(".$cleanType") || hit.url.contains(".$cleanType?", true) -> 2
                "download" in path || "attach" in path -> 1
                else -> 0
            }
        }
        return@withContext (filtered.filter { it.url.startsWith("https://") || it.url.startsWith("http://") }.take(count))
    }

    private fun searchSo360(query: String, count: Int): List<SearchHit> {
        val url = "https://www.so.com/s?q=${URLEncoder.encode(query, "UTF-8")}"
        val html = openConnection(url) { conn ->
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            val body = readAll(conn, 4 * 1024 * 1024)
            if (conn.responseCode != 200) throw IllegalStateException("360 搜索返回 HTTP ${conn.responseCode}")
            decodeHtmlBytes(body)
        }
        val doc = Jsoup.parse(html, "https://www.so.com")
        val out = ArrayList<SearchHit>()
        for (a in doc.select("h3 a[data-mdurl]")) {
            val realUrl = a.attr("data-mdurl").trim()
            val host = runCatching { URI(realUrl).host.orEmpty().lowercase() }.getOrDefault("")
            if (realUrl.isBlank() || host.isBlank() || host.endsWith("so.com") || host.endsWith("360.cn") || host == "360.com") continue
            val title = a.text().trim()
            if (title.isBlank()) continue
            val container = a.closest("li")
            val snippet = (container?.selectFirst("p.res-desc") ?: container?.selectFirst("[data-result-summary]"))?.text()?.trim().orEmpty()
            out += SearchHit(title, realUrl, snippet)
            if (out.size >= count) break
        }
        if (out.isEmpty()) throw IllegalStateException("360 搜索未解析到有效结果，可能触发了验证；可在「设置」切换 Bing / Tavily / Jina 搜索源")
        return out
    }

    private fun decodeHtmlBytes(bytes: ByteArray): String {
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1).lowercase()
        val cs = Regex("charset=([a-z0-9-]+)").find(head)?.groupValues?.get(1)
        return runCatching { String(bytes, java.nio.charset.Charset.forName(cs ?: "UTF-8")) }
            .getOrDefault(String(bytes, Charsets.UTF_8))
    }

    private fun searchBing(query: String, count: Int): List<SearchHit> {
        val url = "https://www.bing.com/search?q=${URLEncoder.encode(query, "UTF-8")}&count=${count.coerceAtMost(20)}&ensearch=1&mkt=zh-CN"
        val html = openConnection(url) { conn ->
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            val body = readAll(conn, 2 * 1024 * 1024)
            if (conn.responseCode != 200) throw IllegalStateException("Bing 返回 HTTP ${conn.responseCode}")
            String(body, Charsets.UTF_8)
        }
        val doc = Jsoup.parse(html, "https://www.bing.com")
        val out = ArrayList<SearchHit>()
        val nodes = doc.select("li.b_algo")
        for (li in nodes) {
            val a = li.selectFirst("h2 a[href]") ?: continue
            val link = unwrapBingUrl(a.absUrl("href").ifBlank { a.attr("href") })
            if (!link.startsWith("http")) continue
            val host = runCatching { URI(link).host }.getOrNull().orEmpty().lowercase()
            if (host.endsWith("bing.com") || host == "go.microsoft.com") continue
            val title = a.text().trim()
            if (title.isBlank()) continue
            val snippet = (li.selectFirst(".b_caption p") ?: li.selectFirst("p"))?.text()?.trim().orEmpty()
            out += SearchHit(title, link, snippet)
            if (out.size >= count) break
        }
        if (out.isEmpty()) throw IllegalStateException("Bing 网页未解析到结果，可能触发了人机验证；可在「设置」切换到 360 / Tavily / Jina 搜索源")
        return out
    }

    private fun searchTavily(query: String, count: Int, apiKey: String): List<SearchHit> {
        require(apiKey.isNotBlank()) { "未填写 Tavily API Key，请到「设置 → 搜索引擎」填写并保存" }
        val payload = JSONObject()
            .put("api_key", apiKey.trim())
            .put("query", query)
            .put("max_results", count)
            .put("search_depth", "basic")
            .toString()
        val json = openConnection("https://api.tavily.com/search") { conn ->
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val body = readAll(conn, 4 * 1024 * 1024)
            if (conn.responseCode != 200) throw IllegalStateException("Tavily 返回 HTTP ${conn.responseCode}：${String(body, Charsets.UTF_8).take(180)}")
            JSONObject(String(body, Charsets.UTF_8))
        }
        val arr = json.optJSONArray("results") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val link = o.optString("url").trim()
                val title = o.optString("title").trim()
                if (link.isBlank() || title.isBlank()) continue
                add(SearchHit(title, link, o.optString("content").trim().take(400)))
            }
        }
    }

    private fun searchJina(query: String, count: Int, apiKey: String): List<SearchHit> {
        require(apiKey.isNotBlank()) { "未填写 Jina API Key，请到「设置 → 搜索引擎」填写并保存" }
        val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val raw = openConnection("https://s.jina.ai/$encoded") { conn ->
            conn.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("X-Return-Format", "text")
            val body = readAll(conn, 6 * 1024 * 1024)
            if (conn.responseCode != 200) throw IllegalStateException("Jina 返回 HTTP ${conn.responseCode}：${String(body, Charsets.UTF_8).take(180)}")
            String(body, Charsets.UTF_8)
        }
        val trimmed = raw.trim()
        val arr: JSONArray? = when {
            trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("data")
            trimmed.startsWith("[") -> JSONArray(trimmed)
            else -> null
        }
        if (arr != null) {
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val link = o.optString("url").trim()
                    val title = o.optString("title").trim()
                    if (link.isBlank()) continue
                    val desc = o.optString("description").ifBlank { o.optString("content").take(300) }
                    add(SearchHit(title.ifBlank { link }, link, desc.trim().take(300)))
                    if (size >= count) break
                }
            }
        }
        return listOf(SearchHit("Jina Search 结果", "https://s.jina.ai/", trimmed.take(600)))
            .filter { trimmed.isNotBlank() }
    }

    private fun unwrapBingUrl(href: String): String {
        if (!href.contains("/ck/")) return href
        val rawQuery = runCatching { URI(href).rawQuery }.getOrNull() ?: return href
        val encoded = rawQuery.split('&').firstOrNull { it.startsWith("u=") }?.substring(2) ?: return href
        val u = URLDecoder.decode(encoded, "UTF-8")
        if (!u.startsWith("a1")) return u.ifBlank { href }
        val b64 = u.removePrefix("a1").replace('-', '+').replace('_', '/')
        val padded = b64 + "=".repeat((4 - b64.length % 4) % 4)
        return runCatching { String(Base64.getDecoder().decode(padded), Charsets.UTF_8) }.getOrDefault(href)
    }

    private inline fun <T> openConnection(url: String, block: (HttpsURLConnection) -> T): T {
        val conn = URL(url).openConnection() as HttpsURLConnection
        conn.connectTimeout = 12_000
        conn.readTimeout = 25_000
        conn.useCaches = false
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
        return try {
            block(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun readAll(conn: HttpsURLConnection, limit: Int): ByteArray {
        val stream = if (conn.responseCode >= 400) conn.errorStream ?: conn.inputStream else conn.inputStream
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > limit) throw IllegalStateException("搜索结果响应过大")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }
}
