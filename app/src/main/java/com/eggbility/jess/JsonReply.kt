package com.eggbility.jess

import org.json.JSONObject

/**
 * Defensive parsing of the AI reply. Pure logic (org.json only), unit tested.
 */
object JsonReply {
    data class Reply(val say: String, val action: String, val arg: String)

    const val REPAIR_PROMPT =
        "Your last reply was not valid JSON. Reply again with ONLY one JSON object: " +
            "{\"say\":\"...\",\"action\":\"...\",\"arg\":\"...\"}. No markdown, no extra text."

    /** Finds the first balanced JSON object in the reply. Handles code fences and extra text. */
    fun extractObject(raw: String): JSONObject? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        var start = s.indexOf('{')
        while (start >= 0) {
            val end = balancedEnd(s, start)
            if (end > start) {
                val candidate = s.substring(start, end + 1)
                try {
                    return JSONObject(candidate)
                } catch (e: Exception) {
                    // Try the next opening brace.
                }
            }
            start = s.indexOf('{', start + 1)
        }
        return null
    }

    private fun balancedEnd(s: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until s.length) {
            val c = s[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
        }
        return -1
    }

    fun parse(raw: String): Reply? {
        val obj = extractObject(raw) ?: return null
        val say = clean(obj.optString("say"), 600)
        val action = obj.optString("action").trim().lowercase().take(40)
        val arg = clean(obj.optString("arg"), 800)
        return Reply(say, action, arg)
    }

    /** Removes control characters and caps the length. */
    fun clean(s: String?, max: Int): String {
        if (s == null) return ""
        val noCtrl = s.filter { it == '\n' || it == '\t' || it.code >= 32 }.trim()
        return if (noCtrl.length > max) noCtrl.substring(0, max) else noCtrl
    }

    /** True when text looks like an error dump, markup or JSON, not a normal reply. */
    fun looksLikeErrorText(s: String): Boolean {
        if (s.length > 500) return true
        val low = s.lowercase()
        val markers = listOf(
            "exception", "stack trace", "traceback", " at ", "<html", "</",
            "http 4", "http 5", "error:", "nullpointer", "```", "{\""
        )
        return markers.any { low.contains(it) }
    }

    /** Plain prose from the model, only when it is safe to show and speak. */
    fun safePlainText(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 500) return null
        val t = clean(trimmed, 400)
        if (t.isEmpty()) return null
        if (t.startsWith("{") || t.startsWith("[")) return null
        if (looksLikeErrorText(t)) return null
        return t
    }
}
