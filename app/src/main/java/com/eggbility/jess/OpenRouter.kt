package com.eggbility.jess

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Failure with a classified kind. Message never contains the API key. */
class OpenRouterException(
    val kind: FailKind,
    val httpCode: Int?,
    message: String
) : IOException(message)

object OpenRouter {
    data class Message(val role: String, val content: String)

    private const val BASE = "https://openrouter.ai/api/v1"

    suspend fun chat(apiKey: String, model: String, messages: List<Message>): String =
        withContext(Dispatchers.IO) {
            val conn = try {
                (URL("$BASE/chat/completions").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 90000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $apiKey")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("HTTP-Referer", "https://github.com/eggbility-collab/jess")
                    setRequestProperty("X-Title", "Didi boi")
                }
            } catch (e: Exception) {
                throw OpenRouterException(FailKind.NETWORK, null, "network")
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
                    val kind = Models.classifyHttp(code, msg)
                    throw OpenRouterException(kind, code, "HTTP $code")
                }
                val content = try {
                    JSONObject(text)
                        .optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content")
                        ?: ""
                } catch (e: JSONException) {
                    throw OpenRouterException(FailKind.UNKNOWN, code, "unreadable reply")
                }
                if (content.isBlank()) {
                    throw OpenRouterException(FailKind.EMPTY, code, "empty reply")
                }
                content
            } catch (e: OpenRouterException) {
                throw e
            } catch (e: IOException) {
                throw OpenRouterException(FailKind.NETWORK, null, "network")
            } catch (e: Exception) {
                throw OpenRouterException(FailKind.UNKNOWN, null, "unknown")
            } finally {
                conn.disconnect()
            }
        }

    /** Lists free chat models: price 0 for prompt and completion, text output only. */
    suspend fun freeModels(): List<String> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL("$BASE/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 25000
                setRequestProperty("X-Title", "Didi boi")
            }
            try {
                if (conn.responseCode !in 200..299) return@withContext emptyList()
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val data = JSONObject(text).optJSONArray("data") ?: return@withContext emptyList()
                val out = ArrayList<String>()
                for (i in 0 until data.length()) {
                    val o = data.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    if (id.isEmpty()) continue
                    val pricing = o.optJSONObject("pricing")
                    val prompt = pricing?.optString("prompt")?.toDoubleOrNull() ?: -1.0
                    val completion = pricing?.optString("completion")?.toDoubleOrNull() ?: -1.0
                    if (prompt != 0.0 || completion != 0.0) continue
                    val arch = o.optJSONObject("architecture")
                    val outs = arch?.optJSONArray("output_modalities")?.let { a ->
                        (0 until a.length()).mapNotNull { idx -> a.optString(idx).takeIf { it.isNotBlank() } }
                    }
                    val modality = arch?.optString("modality")
                    if (!Models.isChatCapable(id, outs, modality)) continue
                    out.add(id)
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
