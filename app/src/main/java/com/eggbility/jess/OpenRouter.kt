package com.eggbility.jess

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object OpenRouter {
    data class Message(val role: String, val content: String)

    private const val BASE = "https://openrouter.ai/api/v1"

    suspend fun chat(apiKey: String, model: String, messages: List<Message>): String =
        withContext(Dispatchers.IO) {
            val conn = (URL("$BASE/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20000
                readTimeout = 90000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("HTTP-Referer", "https://github.com/eggbility-collab/jess")
                setRequestProperty("X-Title", "Jess")
            }
            try {
                val root = JSONObject()
                root.put("model", model)
                root.put("temperature", 0.2)
                root.put("max_tokens", 900)
                val arr = JSONArray()
                for (m in messages) {
                    arr.put(JSONObject().put("role", m.role).put("content", m.content))
                }
                root.put("messages", arr)
                conn.outputStream.use { it.write(root.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() } ?: ""
                if (code !in 200..299) {
                    val msg = try {
                        JSONObject(text).optJSONObject("error")?.optString("message")
                    } catch (e: Exception) {
                        null
                    } ?: "HTTP $code"
                    throw IOException("HTTP $code: $msg")
                }
                val content = JSONObject(text)
                    .optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    ?: ""
                if (content.isBlank()) {
                    throw IOException("The model returned an empty reply. Try another free model in Settings.")
                }
                content
            } finally {
                conn.disconnect()
            }
        }

    /** Lists models that OpenRouter marks as free (price 0 for prompt and completion). */
    suspend fun freeModels(): List<String> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL("$BASE/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 25000
            }
            try {
                if (conn.responseCode !in 200..299) return@withContext emptyList()
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val data = JSONObject(text).optJSONArray("data") ?: return@withContext emptyList()
                val out = ArrayList<String>()
                for (i in 0 until data.length()) {
                    val o = data.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val pricing = o.optJSONObject("pricing")
                    val prompt = pricing?.optString("prompt")?.toDoubleOrNull() ?: -1.0
                    val completion = pricing?.optString("completion")?.toDoubleOrNull() ?: -1.0
                    if (id.isNotEmpty() && prompt == 0.0 && completion == 0.0) out.add(id)
                }
                out.distinct().sorted()
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
