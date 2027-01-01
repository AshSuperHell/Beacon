package cn.beacon

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

data class WorkspaceFile(val path: String, val size: Long, val modified: Long)

//应用空间即原始资料库：学校原始文件按 <学校名>/<分类>/ 建文件夹存放，temp/ 放临时与导入副本
class Workspace(private val context: Context) {
    private val root = File(context.filesDir, "workspace")
    private val maxWriteChars = 512 * 1024
    private val maxAddBytes = 2 * 1024 * 1024

    fun normalizePath(path: String): String {
        val normalized = path.trim().replace('\\', '/').trimStart('/')
        require(normalized.isNotBlank()) { "文件名为空" }
        require(normalized.length <= 240) { "文件路径过长" }
        val parts = normalized.split('/')
        require(parts.none { it.isEmpty() || it == "." || it == ".." }) { "文件路径不合法" }
        return parts.joinToString("/")
    }

    private fun target(path: String): File {
        val normalized = normalizePath(path)
        val base = root.canonicalFile
        val file = File(base, normalized).canonicalFile
        require(file.path.startsWith(base.path + File.separator)) { "文件路径不合法" }
        return file
    }

    fun cleanFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim().ifBlank { "file" }
        return base.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim('.', ' ')
            .take(100).ifBlank { "file" }
    }

    private fun cleanSegment(raw: String): String =
        cleanFileName(raw).replace('/', '_').trim().take(50).ifBlank { "未命名学校" }

    fun normalizeCategory(raw: String): String {
        val value = raw.trim()
        if (value in SOURCE_CATEGORIES) return value
        return when {
            "目录" in value -> "招生目录"
            "计划" in value && "拟" !in value -> "招生计划"
            "复试" in value && ("线" in value || "分数" in value) -> "复试分数线"
            "名单" in value || "拟录取" in value || "录取名单" in value -> "录取名单"
            "报录" in value || "报考" in value || "统计" in value -> "报考统计"
            "章程" in value || "简章" in value -> "招生章程"
            else -> "其他资料"
        }
    }

    fun isTempPath(path: String): Boolean =
        path == TEMP_DIR || path.startsWith("$TEMP_DIR/")

    fun schoolFolderOf(path: String): String? {
        val normalized = normalizePath(path)
        if (isTempPath(normalized)) return null
        val top = normalized.substringBefore('/')
        return top.takeIf { normalized.contains('/') && it.isNotBlank() && it != LEGACY_SOURCES_DIR }
    }

    fun sourceFolder(school: String, category: String): String {
        val name = school.trim()
        require(name.isNotEmpty()) { "下载源文件必须指定学校名称用于归类" }
        val folder = cleanSegment(name)
        require(folder != TEMP_DIR) { "学校名称不能与保留目录 temp 冲突" }
        return "$folder/${normalizeCategory(category)}"
    }

    fun sourceFile(school: String, category: String, fileName: String, reusePath: String? = null): File {
        val folder = sourceFolder(school, category)
        val clean = cleanFileName(fileName)
        val normalized = if (reusePath != null) {
            val safe = normalizePath(reusePath)
            require(schoolFolderOf(safe) != null) { "目标路径不在学校资料文件夹内" }
            safe
        } else {
            uniquePath("$folder/$clean")
        }
        return target(normalized)
    }

    fun normalizeTempPath(raw: String): String {
        val normalized = normalizePath(raw)
        return if (isTempPath(normalized)) normalized else "$TEMP_DIR/$normalized"
    }

    fun writeTemp(rawPath: String, text: String): String = writeText(normalizeTempPath(rawPath), text)

    fun tempIncomingFile(): File =
        File(root, ".incoming").apply { mkdirs() }.let { dir -> File(dir, "download-${System.nanoTime()}.part") }

    fun sourceIndexFile(): File = File(root, ".sources-index.json")

    private fun uniquePath(raw: String): String {
        val normalized = normalizePath(raw)
        val dir = normalized.substringBeforeLast('/', "")
        val clean = normalized.substringAfterLast('/')
        val dot = clean.lastIndexOf('.')
        val stem = if (dot > 0) clean.substring(0, dot) else clean
        val suffix = if (dot > 0) clean.substring(dot) else ""
        var candidate = normalized
        var index = 1
        while (target(candidate).exists()) {
            val next = "$stem-$index$suffix"
            candidate = if (dir.isEmpty()) next else "$dir/$next"
            index++
        }
        return candidate
    }

    fun list(): List<WorkspaceFile> {
        val base = root.canonicalFile
        if (!base.exists()) return emptyList()
        return runCatching {
            base.walkTopDown().filter { file ->
                file.isFile && file.relativeTo(base).invariantSeparatorsPath.split('/').none { it.startsWith('.') }
            }.map { file ->
                WorkspaceFile(file.relativeTo(base).invariantSeparatorsPath, file.length(), file.lastModified())
            }.sortedBy { it.path }.toList()
        }.getOrDefault(emptyList())
    }

    fun fileFor(path: String): File? = runCatching { target(path).takeIf { it.isFile } }.getOrNull()

    fun relativePath(file: File): String =
        file.canonicalFile.relativeTo(root.canonicalFile).invariantSeparatorsPath

    fun exists(path: String): Boolean = runCatching { target(path).isFile }.getOrDefault(false)

    fun size(path: String): Long = runCatching { target(path).length() }.getOrDefault(0)

    fun readText(path: String): String? = runCatching {
        val file = target(path)
        if (!file.isFile || file.length() > maxAddBytes * 25) return null
        decodeText(file.readBytes())
    }.getOrNull()

    fun writeText(path: String, text: String): String {
        require(text.length <= maxWriteChars) { "文件内容超过 512KB 上限" }
        val normalized = normalizePath(path)
        val file = target(normalized)
        file.parentFile?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
        return normalized
    }

    fun addBytes(name: String, bytes: ByteArray, folder: String = TEMP_DIR): String {
        require(bytes.size <= maxAddBytes) { "文件超过 2MB 上限" }
        val folderPath = normalizePath(folder)
        require(folderPath == TEMP_DIR || schoolFolderOf("$folderPath/_") != null) { "添加目录只支持 temp 或学校文件夹" }
        val path = uniquePath("$folderPath/${cleanFileName(name)}")
        val file = target(path)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        return path
    }

    fun delete(path: String): Boolean {
        val normalized = normalizePath(path)
        val file = target(normalized)
        if (!file.isFile) return false
        val deleted = file.delete()
        var parent = file.parentFile
        val base = root.canonicalFile
        while (deleted && parent != null && parent.canonicalFile != base) {
            if (!parent.delete()) break
            parent = parent.parentFile
        }
        return deleted
    }

    suspend fun importUri(uri: Uri): String? = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= maxAddBytes) { "文件超过 2MB 上限" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        }.getOrNull() ?: return@withContext null
        if (bytes.isEmpty()) return@withContext null
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull() ?: "文件"
        runCatching { addBytes(name, bytes, TEMP_DIR) }.getOrNull()
    }

    fun migrateLegacyRoot(): Boolean {
        val prefs = context.getSharedPreferences("choices", Context.MODE_PRIVATE)
        if (prefs.getInt("workspace.layout", 1) >= 3) return false
        val base = root.canonicalFile
        base.mkdirs()
        val tempRoot = File(base, TEMP_DIR).apply { mkdirs() }
        base.listFiles().orEmpty()
            .filter { it.name != TEMP_DIR && it.name != LEGACY_SOURCES_DIR && !it.name.startsWith('.') }
            .forEach { child ->
                var dest = File(tempRoot, child.name)
                var index = 1
                while (dest.exists()) dest = File(tempRoot, "${index++}-${child.name}")
                runCatching { child.renameTo(dest) }
            }
        val legacySources = File(base, LEGACY_SOURCES_DIR)
        if (legacySources.isDirectory) {
            legacySources.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith('.') }.forEach { schoolDir ->
                val targetSchoolDir = File(base, schoolDir.name)
                moveChildren(schoolDir, targetSchoolDir)
                schoolDir.deleteRecursively()
            }
            legacySources.deleteRecursively()
        }
        val indexFile = sourceIndexFile()
        if (indexFile.isFile) {
            runCatching {
                val json = org.json.JSONObject(indexFile.readText(Charsets.UTF_8))
                val updated = org.json.JSONObject()
                json.keys().forEach { key ->
                    val newKey = if (key.startsWith("$LEGACY_SOURCES_DIR/")) key.removePrefix("$LEGACY_SOURCES_DIR/") else key
                    if (exists(newKey)) updated.put(newKey, json.getJSONObject(key))
                }
                writeIndexAtomic(indexFile, updated)
            }
        }
        prefs.edit().putInt("workspace.layout", 3).apply()
        return true
    }

    private fun moveChildren(from: File, into: File) {
        into.mkdirs()
        from.listFiles().orEmpty().forEach { child ->
            val dest = File(into, child.name)
            if (child.isDirectory && dest.isDirectory) {
                moveChildren(child, dest)
                child.delete()
            } else if (dest.exists()) {
                var renamed = File(into, "1-${child.name}")
                var index = 1
                while (renamed.exists()) renamed = File(into, "${++index}-${child.name}")
                if (!child.renameTo(renamed)) child.copyTo(renamed).also { child.delete() }
            } else {
                if (!child.renameTo(dest)) child.copyTo(dest).also { child.delete() }
            }
        }
    }

    private fun writeIndexAtomic(file: File, json: org.json.JSONObject) {
        val tmp = File(file.parentFile, ".sources-index.tmp")
        tmp.writeText(json.toString(), Charsets.UTF_8)
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }

    companion object {
        const val TEMP_DIR = "temp"
        const val LEGACY_SOURCES_DIR = "sources"
        val SOURCE_CATEGORIES = listOf("招生目录", "招生计划", "复试分数线", "录取名单", "报考统计", "招生章程", "其他资料")

        fun decodeText(bytes: ByteArray): String {
            val utf8 = runCatching {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()
            }.getOrNull()
            return (utf8 ?: String(bytes, Charset.forName("GB18030"))).removePrefix("\uFEFF")
        }
    }
}
