package cn.beacon

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

private const val MAX_PAGE_BYTES = 2 * 1024 * 1024
private const val MAX_TEXT_CHARS = 200_000

data class FetchedPage(
    val url: String,
    val title: String,
    val text: String,
    val links: List<Pair<String, String>> = emptyList(),
)

private fun checkedUri(raw: String): URI {
    val uri = runCatching { URI(raw.trim()) }.getOrElse { throw IllegalArgumentException("链接格式不正确") }
    require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) { "只支持访问 https 网页" }
    return uri
}

//只抓用户或数据给出的 https 页面，不跟随跨域跳转
suspend fun fetchWebPage(raw: String): FetchedPage = withContext(Dispatchers.IO) {
    var uri = checkedUri(raw)
    repeat(3) {
        val connection = URL(uri.toString()).openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) Beacon/0.8")
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5")
            val status = connection.responseCode
            if (status in 300..399) {
                val location = connection.getHeaderField("Location") ?: throw IOException("网页跳转缺少地址")
                val next = checkedUri(uri.resolve(location).toString())
                uri = next
                return@repeat
            }
            if (status != 200) throw IOException("网页返回 $status")
            val contentType = connection.contentType.orEmpty().lowercase()
            val length = connection.contentLengthLong
            if (length > MAX_PAGE_BYTES) throw IOException("网页超过 2MB 上限")
            val bytes = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_PAGE_BYTES) throw IOException("网页超过 2MB 上限")
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val isBinaryHeader = contentType.contains("pdf") || contentType.contains("octet-stream") ||
                contentType.contains("msword") || contentType.contains("officedocument") || contentType.contains("ms-excel")
            if (isBinaryHeader || (bytes.size >= 5 && String(bytes, 0, 5, Charsets.ISO_8859_1) == "%PDF-")) {
                throw IOException("该链接返回的是 PDF/Office 文件而非网页，请改用 download_source_file 下载到院校源数据后读取")
            }
            val html = decodeHtml(bytes)
            val doc = Jsoup.parse(html, uri.toString())
            val links = extractLinks(doc)
            return@withContext FetchedPage(uri.toString(), pageTitle(doc, uri), extractText(doc), links)
        } finally {
            connection.disconnect()
        }
    }
    throw IOException("网页跳转次数过多")
}

private fun decodeHtml(bytes: ByteArray): String {
    val utf8 = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()
    if (utf8 != null) return utf8.removePrefix("\uFEFF")
    return String(bytes, java.nio.charset.Charset.forName("GB18030"))
}

private fun pageTitle(doc: Document, uri: URI): String {
    val title = doc.title().trim()
    if (title.isNotBlank()) return title.take(160)
    val h1 = doc.selectFirst("h1")?.text()?.trim().orEmpty()
    return if (h1.isNotBlank()) h1.take(160) else uri.host
}

private fun extractLinks(doc: Document): List<Pair<String, String>> =
    doc.select("a[href]").mapNotNull { link ->
        val href = link.absUrl("href").ifBlank { link.attr("href") }
        if (!href.startsWith("https://")) return@mapNotNull null
        val label = link.text().trim().replace(Regex("\\s+"), " ").take(100)
        if (label.isBlank()) return@mapNotNull null
        label to href
    }.distinctBy { it.second }.take(40)

private fun extractText(doc: Document): String {
    doc.select("script,style,noscript,svg,iframe,form,header,footer,nav,aside").remove()
    val root = doc.selectFirst("article") ?: doc.selectFirst("main")
        ?: doc.selectFirst(".wp_articlecontent,.v_news_content,.article-content,.content,#content")
        ?: doc.body()
    val lines = root.wholeText().lines().map { line ->
        line.trim().replace(Regex("[ \\t\\u00a0\\u3000]+"), " ")
    }.filter(String::isNotEmpty)
    return lines.joinToString("\n").take(MAX_TEXT_CHARS)
}
