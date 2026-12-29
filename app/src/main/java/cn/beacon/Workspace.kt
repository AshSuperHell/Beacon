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

//应用空间只暴露相对路径，所有读写都必须落在 filesDir/workspace 内
class Workspace(private val context: Context) {
    private val root = File(context.filesDir, "workspace")
    private val maxWriteChars = 512 * 1024
    private val maxAddBytes = 2 * 1024 * 1024

    fun normalizePath(path: String): String {
        val normalized = path.trim().replace('\\', '/').trimStart('/')
        require(normalized.isNotBlank()) { "文件名为空" }
        require(normalized.length <= 200) { "文件路径过长" }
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

    private fun cleanName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim().ifBlank { "file" }
        return base.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").take(80).ifBlank { "file" }
    }

    private fun uniquePath(name: String, folder: String = ""): String {
        val clean = cleanName(name)
        val baseFolder = folder.trim('/').let { if (it.isBlank()) "" else "$it/" }
        val dot = clean.lastIndexOf('.')
        val stem = if (dot > 0) clean.substring(0, dot) else clean
        val suffix = if (dot > 0) clean.substring(dot) else ""
        var candidate = "$baseFolder$clean"
        var index = 1
        while (target(candidate).exists()) {
            candidate = "$baseFolder$stem-$index$suffix"
            index++
        }
        return candidate
    }

    fun list(): List<WorkspaceFile> {
        val base = root.canonicalFile
        if (!base.exists()) return emptyList()
        return runCatching {
            base.walkTopDown().filter { it.isFile }.map { file ->
                WorkspaceFile(file.relativeTo(base).invariantSeparatorsPath, file.length(), file.lastModified())
            }.sortedByDescending { it.modified }.toList()
        }.getOrDefault(emptyList())
    }

    fun exists(path: String): Boolean = runCatching { target(path).isFile }.getOrDefault(false)

    fun size(path: String): Long = runCatching { target(path).length() }.getOrDefault(0)

    fun readText(path: String): String? = runCatching {
        val file = target(path)
        if (!file.isFile) return null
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

    fun addBytes(name: String, bytes: ByteArray): String {
        require(bytes.size <= maxAddBytes) { "文件超过 2MB 上限" }
        val path = uniquePath(name)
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
        runCatching { addBytes(name, bytes) }.getOrNull()
    }

    companion object {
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
