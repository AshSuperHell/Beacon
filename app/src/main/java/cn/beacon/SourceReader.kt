package cn.beacon

import android.content.Context
import android.util.Xml
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.zip.ZipInputStream

object SourceReader {
    private const val MAX_EXTRACT_CHARS = 1_500_000
    private const val MAX_XML_BYTES = 48 * 1024 * 1024

    private val cache = object : LinkedHashMap<String, String>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 8
    }
    @Volatile private var pdfInitialized = false

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun isPdf(name: String): Boolean = extension(name) == "pdf"

    fun canExtractText(name: String): Boolean = extension(name) in setOf("pdf", "docx", "xlsx")

    fun isLegacyOffice(name: String): Boolean = extension(name) in setOf("doc", "xls")

    fun extractText(context: Context, file: File): String {
        val key = "${file.absolutePath}:${file.lastModified()}:${file.length()}"
        synchronized(cache) { cache[key] }?.let { return it }
        val text = when (extension(file.name)) {
            "pdf" -> extractPdf(context, file)
            "docx" -> extractDocx(file)
            "xlsx" -> extractXlsx(file)
            "doc", "xls" -> throw IllegalArgumentException("老版 .${extension(file.name)} 暂不支持内嵌提取正文，可点右上角按钮用外部应用打开原版")
            else -> Workspace.decodeText(file.readBytes())
        }.let {
            val cleaned = it.replace(Regex("\n{4,}"), "\n\n\n").trim()
            if (cleaned.length > MAX_EXTRACT_CHARS) cleaned.take(MAX_EXTRACT_CHARS) + "\n（提取文本过长，已截断至 150 万字）" else cleaned
        }
        synchronized(cache) { cache[key] = text }
        return text
    }

    private fun extractPdf(context: Context, file: File): String {
        if (!pdfInitialized) synchronized(this) {
            if (!pdfInitialized) {
                PDFBoxResourceLoader.init(context.applicationContext)
                pdfInitialized = true
            }
        }
        return PDDocument.load(file).use { doc ->
            PDFTextStripper().apply {
                sortByPosition = true
            }.getText(doc).let { raw ->
                if (raw.isBlank()) "（PDF 共 ${doc.numberOfPages} 页，未提取到文字；可能是扫描件，可直接在应用内查看原版页面。）" else raw
            }
        }
    }

    private fun extractDocx(file: File): String {
        val xml = readZipEntry(file, "word/document.xml")
            ?: throw IllegalArgumentException("文件不是有效的 docx 文档")
        val parser = Xml.newPullParser()
        parser.setInput(xml.inputStream(), "UTF-8")
        val sb = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            val name = parser.name.orEmpty().substringAfterLast(':')
            if (event == XmlPullParser.START_TAG) {
                when (name) {
                    "t" -> {
                        val text = runCatching { parser.nextText() }.getOrDefault("")
                        sb.append(text)
                        event = parser.eventType
                        continue
                    }
                    "tab" -> sb.append('\t')
                    "br" -> sb.append('\n')
                }
            } else if (event == XmlPullParser.END_TAG) {
                when (name) {
                    "tc" -> sb.append("\t")
                    "tr", "p" -> sb.append('\n')
                }
            }
            if (sb.length > MAX_EXTRACT_CHARS) break
            event = parser.next()
        }
        return sb.toString().lines().joinToString("\n") { it.trimEnd() }
    }

    private class SheetRef(val name: String, val path: String)

    private fun extractXlsx(file: File): String {
        var sharedXml: ByteArray? = null
        var workbookXml: ByteArray? = null
        var relsXml: ByteArray? = null
        ZipInputStream(FileInputStream(file)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                when {
                    entry.name == "xl/sharedStrings.xml" -> sharedXml = readZipBytes(zip)
                    entry.name == "xl/workbook.xml" -> workbookXml = readZipBytes(zip)
                    entry.name == "xl/_rels/workbook.xml.rels" -> relsXml = readZipBytes(zip)
                }
                entry = zip.nextEntry
            }
        }
        val shared = if (sharedXml != null) parseSharedStrings(sharedXml!!) else emptyList()
        val rels = if (relsXml != null) parseRels(relsXml!!) else emptyMap()
        val sheets = if (workbookXml != null) parseSheets(workbookXml!!, rels) else emptyList()
        if (sheets.isEmpty()) throw IllegalArgumentException("未在 xlsx 中读取到工作表")
        val sb = StringBuilder()
        for (sheet in sheets) {
            sb.append("\n=== 工作表：").append(sheet.name).append(" ===\n")
            var rowsInSheet = 0
            val sheetXml = readZipEntry(file, sheet.path)
            if (sheetXml == null) {
                sb.append("（工作表文件缺失）\n")
                continue
            }
            run {
                val parser = Xml.newPullParser()
                parser.setInput(java.io.ByteArrayInputStream(sheetXml), "UTF-8")
                var event = parser.eventType
                val rowCells = sortedMapOf<Int, String>()
                var cellRef = ""
                var cellType = ""
                var inV = false
                var inInlineT = false
                val inlineSb = StringBuilder()
                while (event != XmlPullParser.END_DOCUMENT && sb.length < MAX_EXTRACT_CHARS && rowsInSheet < 20000) {
                    val name = parser.name.orEmpty().substringAfterLast(':')
                    when (event) {
                        XmlPullParser.START_TAG -> when (name) {
                            "row" -> { rowCells.clear() }
                            "c" -> {
                                cellRef = parser.getAttributeValue(null, "r").orEmpty()
                                cellType = parser.getAttributeValue(null, "t").orEmpty()
                                inlineSb.setLength(0)
                            }
                            "v" -> inV = true
                            "t" -> if (cellType == "inlineStr") inInlineT = true
                        }
                        XmlPullParser.TEXT -> {
                            if (inV) parser.text?.let { value ->
                                if (cellType != "inlineStr") {
                                    val text = when (cellType) {
                                        "s" -> value.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                                        "b" -> if (value.trim() == "1") "TRUE" else "FALSE"
                                        else -> value
                                    }
                                    if (text.isNotEmpty()) rowCells[columnIndex(cellRef)] = text
                                }
                            }
                            if (inInlineT) inlineSb.append(parser.text.orEmpty())
                        }
                        XmlPullParser.END_TAG -> when (name) {
                            "v" -> inV = false
                            "t" -> inInlineT = false
                            "c" -> if (cellType == "inlineStr" && inlineSb.isNotEmpty()) {
                                rowCells[columnIndex(cellRef)] = inlineSb.toString()
                            }
                            "row" -> {
                                if (rowCells.isNotEmpty()) {
                                    val maxCol = rowCells.keys.last()
                                    if (maxCol < 200) {
                                        val line = (0..maxCol).joinToString("\t") { rowCells[it].orEmpty() }.trimEnd('\t')
                                        sb.append(line).append('\n')
                                        rowsInSheet++
                                    }
                                }
                            }
                        }
                    }
                    event = parser.next()
                }
            }
            if (sb.length >= MAX_EXTRACT_CHARS) break
        }
        return sb.toString()
    }

    private fun columnIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1)
            else if (ch in 'a'..'z') n = n * 26 + (ch - 'a' + 1)
            else break
        }
        return (n - 1).coerceAtLeast(0)
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val out = ArrayList<String>()
        val parser = Xml.newPullParser()
        parser.setInput(bytes.inputStream(), "UTF-8")
        var event = parser.eventType
        var insideSi = false
        val cur = StringBuilder()
        while (event != XmlPullParser.END_DOCUMENT) {
            val name = parser.name.orEmpty().substringAfterLast(':')
            when (event) {
                XmlPullParser.START_TAG -> when (name) {
                    "si" -> { insideSi = true; cur.setLength(0) }
                    "t" -> if (insideSi) cur.append(runCatching { parser.nextText() }.getOrDefault(""))
                }
                XmlPullParser.END_TAG -> if (name == "si") {
                    out.add(cur.toString())
                    insideSi = false
                    if (out.size > 500_000) return out
                }
            }
            event = parser.next()
        }
        return out
    }

    private fun parseRels(bytes: ByteArray): Map<String, String> {
        val map = HashMap<String, String>()
        val parser = Xml.newPullParser()
        parser.setInput(bytes.inputStream(), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.orEmpty().substringAfterLast(':') == "Relationship") {
                val id = parser.getAttributeValue(null, "Id").orEmpty()
                val target = parser.getAttributeValue(null, "Target").orEmpty().replace('\\', '/')
                val normalized = when {
                    target.startsWith("/") -> target.removePrefix("/")
                    target.startsWith("xl/") -> target
                    else -> "xl/$target"
                }.let { normalizeZipPath(it) }
                if (id.isNotEmpty()) map[id] = normalized
            }
            event = parser.next()
        }
        return map
    }

    private fun normalizeZipPath(path: String): String {
        val parts = ArrayList<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(part)
            }
        }
        return parts.joinToString("/")
    }

    private fun parseSheets(bytes: ByteArray, rels: Map<String, String>): List<SheetRef> {
        val out = ArrayList<SheetRef>()
        val parser = Xml.newPullParser()
        parser.setInput(bytes.inputStream(), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.orEmpty().substringAfterLast(':') == "sheet") {
                val name = parser.getAttributeValue(null, "name") ?: "Sheet${out.size + 1}"
                val rid = parser.getAttributeValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                    ?: parser.getAttributeValue(null, "r:id") ?: parser.getAttributeValue(null, "id")
                    ?: out.size.toString()
                val path = rels[rid] ?: "xl/worksheets/sheet${out.size + 1}.xml"
                out.add(SheetRef(name, path))
            }
            event = parser.next()
        }
        return out
    }

    private fun readZipEntry(file: File, entryName: String): ByteArray? {
        ZipInputStream(FileInputStream(file)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == entryName) return readZipBytes(zip)
                entry = zip.nextEntry
            }
        }
        return null
    }

    private fun readZipBytes(zip: ZipInputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            if (out.size() + n > MAX_XML_BYTES) throw IllegalArgumentException("Office 文件内 XML 过大，暂不支持提取")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
