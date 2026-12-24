package com.eggbility.jess

/**
 * Pure preference rules (no Android calls) so they can be unit tested.
 */
object PrefsLogic {
    const val DEFAULT_ASSISTANT_NAME = "Didi boi"
    const val OLD_DEFAULT_NAME = "Jess"

    val KNOWN_KEYS = setOf(
        "api_key", "model", "assistant_name", "mode",
        "wake_enabled", "wake_phrase", "wake_sensitivity"
    )

    /** Copies known, type-safe settings from an old plaintext preference file. */
    fun migrateLegacyEntries(legacy: Map<String, *>): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for ((k, v) in legacy) {
            if (k !in KNOWN_KEYS || v == null) continue
            when (k) {
                "api_key", "model", "assistant_name", "mode", "wake_phrase" ->
                    if (v is String) out[k] = v
                "wake_enabled" ->
                    if (v is Boolean) out[k] = v
                "wake_sensitivity" ->
                    if (v is Int) out[k] = v.coerceIn(0, 2)
            }
        }
        return out
    }

    /** Old default name "Jess" moves to "Didi boi"; a custom name is kept. */
    fun sanitizeAssistantName(stored: String?): String {
        val v = stored?.trim().orEmpty()
        if (v.isEmpty() || v.equals(OLD_DEFAULT_NAME, ignoreCase = true)) return DEFAULT_ASSISTANT_NAME
        return v
    }

    fun sanitizeMode(v: String?): String = if (v == "background") "background" else "watch"

    fun sanitizeSensitivity(v: Int): Int = v.coerceIn(0, 2)

    /** Delete the plaintext file only after every entry was written to encrypted storage. */
    fun shouldDeleteLegacyFile(hasLegacy: Boolean, migratedAllOk: Boolean): Boolean =
        hasLegacy && migratedAllOk
}
