package cn.beacon

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

data class AiModel(val id: String, val name: String) {
    val label: String get() = name.ifBlank { id }
}

internal object AiModels {
    fun endpoint(baseUrl: String): String =
        baseUrl.trim().trimEnd('/').ifBlank { "https://api.deepseek.com" } + "/models"

    suspend fun fetch(key: String, baseUrl: String): List<AiModel> = withContext(Dispatchers.IO) {
        require(key.isNotBlank()) { "请先填写 API 密钥" }
        val url = runCatching { URL(endpoint(baseUrl)) }.getOrElse { throw IllegalArgumentException("接口地址格式不正确") }
        val connection = (url.openConnection() as? HttpURLConnection) ?: throw IOException("接口地址不支持")
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.useCaches = false
            connection.setRequestProperty("Authorization", "Bearer ${key.trim()}")
            connection.setRequestProperty("Accept", "application/json")
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { it.readBytes().toString(StandardCharsets.UTF_8) }.orEmpty()
            if (status !in 200..299) throw IOException(errorMessage(status, body))
            parse(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun errorMessage(status: Int, body: String): String {
        val detail = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }
            .getOrNull().orEmpty().trim()
        val base = when (status) {
            401 -> "API 密钥无效（401）"
            402 -> "账户余额不足（402）"
            404 -> "接口地址没有模型列表（404）"
            else -> "读取模型列表失败（$status）"
        }
        return if (detail.isBlank()) base else "$base：${detail.take(120)}"
    }

    private fun parse(body: String): List<AiModel> {
        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
        val list = buildList {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                if (id.isNotEmpty()) add(AiModel(id, item.optString("name").trim()))
            }
        }
        require(list.isNotEmpty()) { "接口没有返回可用模型" }
        return list
    }

    fun encode(list: List<AiModel>): String {
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name)) }
        return array.toString()
    }

    fun decode(raw: String?): List<AiModel> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id").trim()
                    if (id.isNotEmpty()) add(AiModel(id, item.optString("name").trim()))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun defaultChoice(list: List<AiModel>): String {
        val preferred = list.firstOrNull {
            it.id.contains("flash", ignoreCase = true) || it.name.contains("flash", ignoreCase = true)
        }
        return (preferred ?: list.firstOrNull())?.id.orEmpty()
    }
}
