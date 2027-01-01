package cn.beacon

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.zip.ZipFile

private const val MAX_SOURCE_BYTES = 50L * 1024 * 1024

data class SourceDownloadResult(
    val path: String,
    val school: String,
    val category: String,
    val size: Long,
    val sha256: String,
    val reused: Boolean,
    val extractedChars: Int,
    val extractNote: String,
)

//下载官方 PDF/Word/Excel 源文件并按 <学校名>/<分类>/ 归档到资料库，写临时区校验通过后原子落盘
suspend fun downloadSourceFile(
    context: Context,
    workspace: Workspace,
    rawUrl: String,
    school: String,
    category: String,
    fileName: String = "",
): SourceDownloadResult = withContext(Dispatchers.IO) {
    val schoolName = school.trim()
    require(schoolName.isNotEmpty()) { "必须提供 school（学校全名）以便归档" }
    val categoryName = workspace.normalizeCategory(category)
    workspace.sourceFolder(schoolName, categoryName)

    var current = URI(rawUrl.trim()).also { uri ->
        require(uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null) {
            "url 必须是合法的 http 或 https 链接"
        }
    }

    val partFile = workspace.tempIncomingFile()
    try {
        var finalNameHint = fileName.trim()
        var contentType = ""
        var redirectDone = 0
        val digest = MessageDigest.getInstance("SHA-256")
        while (true) {
            val conn = URL(current.toString()).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 12_000
                conn.readTimeout = 30_000
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) Beacon/0.8")
                conn.setRequestProperty("Accept", "application/pdf,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,application/msword,application/vnd.ms-excel,*/*;q=0.5")
                val status = conn.responseCode
                if (status in 300..399) {
                    if (redirectDone >= 3) throw IllegalArgumentException("下载重定向次数过多")
                    val location = conn.getHeaderField("Location") ?: throw IllegalArgumentException("下载跳转缺少地址")
                    current = current.resolve(URI(location))
                    if (current.scheme !in listOf("https", "http") || current.host.isNullOrBlank()) throw IllegalArgumentException("下载跳转地址不合法")
                    redirectDone++
                    continue
                }
                if (status != 200) throw IllegalArgumentException("下载失败：服务器返回 HTTP $status")
                contentType = conn.contentType.orEmpty().lowercase()
                val length = conn.contentLengthLong
                if (length > MAX_SOURCE_BYTES) throw IllegalArgumentException("文件超过 50MB 上限（Content-Length=$length）")
                if (finalNameHint.isBlank()) finalNameHint = dispositionFileName(conn.getHeaderField("Content-Disposition"))
                if (finalNameHint.isBlank()) {
                    finalNameHint = runCatching { URLDecoder.decode(current.path.substringAfterLast('/'), "UTF-8") }
                        .getOrDefault("")
                }
                FileOutputStream(partFile).use { out ->
                    conn.inputStream.use { input ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            check(partFile.length() + n <= MAX_SOURCE_BYTES) { "文件超过 50MB 上限" }
                            out.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                        }
                    }
                }
                break
            } finally {
                conn.disconnect()
            }
        }

        if (partFile.length() <= 0L) throw IllegalArgumentException("下载到的文件为空")
        val head = ByteArray(8)
        FileInputStream(partFile).use { it.read(head) }
        val extHint = finalNameHint.substringAfterLast('.', "").lowercase()
        val ext = detectFileExtension(partFile, head, extHint, contentType)
            ?: throw IllegalArgumentException("链接返回的不是 PDF/Word/Excel 文件（可能是网页或登录验证页），请确认直链")
        val cleanName = workspace.cleanFileName(finalNameHint.ifBlank { "source.$ext" })
        val stem = cleanName.substringBeforeLast('.', cleanName).trim().ifBlank { "source" }
        val targetName = "$stem.$ext"

        val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
        val index = readIndex(workspace)
        val existingPath = findPathByUrl(index, rawUrl.trim(), current.toString())
        val sameContent = existingPath != null && index.optJSONObject(existingPath)?.optString("sha256") == shaHex
        val targetFile = if (existingPath != null) {
            workspace.sourceFile(schoolName, categoryName, targetName, reusePath = existingPath)
        } else {
            workspace.sourceFile(schoolName, categoryName, targetName)
        }
        val relativePath = workspace.relativePath(targetFile)
        if (!sameContent || !targetFile.isFile) {
            targetFile.parentFile?.mkdirs()
            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
        } else {
            partFile.delete()
        }

        val meta = JSONObject()
            .put("url", current.toString())
            .put("school", schoolName)
            .put("category", categoryName)
            .put("size", targetFile.length())
            .put("sha256", shaHex)
            .put("downloadedAt", System.currentTimeMillis())
        index.put(relativePath, meta)
        writeIndex(workspace, index)

        var extractedChars = 0
        var extractNote = ""
        when (ext) {
            "pdf", "docx", "xlsx" -> try {
                extractedChars = SourceReader.extractText(context, targetFile).length
                if (extractedChars < 50) extractNote = "提取到的文字很少，可能是扫描版文件；可在应用空间直接查看原版页面。"
            } catch (e: Exception) {
                extractNote = "已下载留存，但提取正文失败：${e.message ?: "解析异常"}"
            }
            else -> extractNote = "老版 .$ext 格式仅留存原件，暂不支持应用内文本提取。"
        }

        SourceDownloadResult(
            path = relativePath,
            school = schoolName,
            category = categoryName,
            size = targetFile.length(),
            sha256 = shaHex.take(16),
            reused = sameContent,
            extractedChars = extractedChars,
            extractNote = extractNote,
        )
    } finally {
        runCatching { if (partFile.exists()) partFile.delete() }
    }
}

private fun detectFileExtension(file: File, head: ByteArray, extHint: String, contentType: String): String? {
    val textStart = String(head, Charsets.ISO_8859_1).trimStart()
    if (textStart.startsWith("<") && (contentType.contains("html") || textStart.startsWith("<html", true) || textStart.startsWith("<!doctype", true))) {
        return null
    }
    val pdfMagic = head.size >= 5 && head[0] == '%'.code.toByte() && head[1] == 'P'.code.toByte() &&
        head[2] == 'D'.code.toByte() && head[3] == 'F'.code.toByte() && head[4] == '-'.code.toByte()
    if (pdfMagic) return "pdf"

    val zipMagic = head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte()
    if (zipMagic) {
        ZipFile(file).use { zip ->
            return when {
                zip.getEntry("word/document.xml") != null -> "docx"
                zip.getEntry("xl/workbook.xml") != null -> "xlsx"
                extHint == "docx" -> "docx"
                extHint == "xlsx" -> "xlsx"
                else -> null
            }
        }
    }

    val oleMagic = head.size >= 8 && head.take(8).toByteArray().contentEquals(
        byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte())
    )
    if (oleMagic) return if (extHint == "xls") "xls" else "doc"

    if (extHint == "csv" && !contentType.contains("html")) return "csv"
    return null
}

private fun dispositionFileName(header: String?): String {
    if (header.isNullOrBlank()) return ""
    val star = Regex("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;]+)", RegexOption.IGNORE_CASE).find(header)?.groupValues?.get(1)
    if (!star.isNullOrBlank()) return runCatching { URLDecoder.decode(star.trim(), "UTF-8") }.getOrDefault(star)
    return Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(header)?.groupValues?.get(1)?.trim().orEmpty()
}

private fun readIndex(workspace: Workspace): JSONObject {
    val file = workspace.sourceIndexFile()
    if (!file.exists()) return JSONObject()
    return runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrDefault(JSONObject())
}

private fun writeIndex(workspace: Workspace, index: JSONObject) {
    val file = workspace.sourceIndexFile()
    val tmp = File(file.parentFile, ".sources-index.tmp")
    tmp.writeText(index.toString(), Charsets.UTF_8)
    if (file.exists()) file.delete()
    tmp.renameTo(file)
}

private fun findPathByUrl(index: JSONObject, originalUrl: String, finalUrl: String): String? {
    for (key in index.keys()) {
        val obj = index.optJSONObject(key) ?: continue
        val u = obj.optString("url")
        if (u == originalUrl || u == finalUrl) return key
    }
    return null
}
