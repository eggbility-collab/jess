package com.eggbility.jess

/** Why an AI request failed, in a form the app can act on. */
enum class FailKind { AUTH, PAYMENT, RATE_LIMIT, MODEL_UNAVAILABLE, EMPTY, NETWORK, SERVER, UNKNOWN }

/**
 * Free-model policy and fallback rules. Pure logic, no Android calls, so it can be unit tested.
 */
object Models {
    const val DEFAULT_MODEL = "z-ai/glm-5.3:free"
    const val OLD_DEFAULT_MODEL = "meta-llama/llama-3.3-70b-instruct:free"

    /** Free chat backups, tried in this order when the selected model fails. */
    val FALLBACK_MODELS = listOf(
        "nvidia/nemotron-3.5-lightning:free",
        "google/gemma-4-31b-it:free",
        "particle-ai/particle-1:free"
    )

    private val KNOWN_DEAD = setOf(OLD_DEFAULT_MODEL)

    private val NON_CHAT_PREFIXES = listOf(
        "google/lyria",
        "openai/whisper",
        "openai/gpt-image",
        "openai/gpt-audio",
        "black-forest-labs/"
    )

    fun isFreeModelId(id: String): Boolean {
        val v = id.trim()
        if (v.isEmpty()) return false
        return v.endsWith(":free") || v == "openrouter/free"
    }

    fun isNonChatId(id: String): Boolean {
        val v = id.trim().lowercase()
        if (v.contains(":tee") || v.contains(":batch")) return true
        if (NON_CHAT_PREFIXES.any { v.startsWith(it) }) return true
        if (v.endsWith("-tts") || v.contains("whisper") || v.contains("embedding")) return true
        return false
    }

    /**
     * True when the model can answer with text only. Image/audio output models are not chat models.
     */
    fun isChatCapable(id: String, outputModalities: List<String>?, modality: String?): Boolean {
        if (isNonChatId(id)) return false
        val outs = outputModalities.orEmpty().map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (outs.isNotEmpty()) return outs.all { it == "text" }
        val mod = modality?.trim()?.lowercase().orEmpty()
        if (mod.contains("->")) return mod.substringAfterLast("->").trim() == "text"
        return true
    }

    /** Returns a usable free chat model. Dead, non-free, empty or non-chat values move to the default. */
    fun sanitizeModel(stored: String?): String {
        val v = stored?.trim().orEmpty()
        if (v.isEmpty()) return DEFAULT_MODEL
        if (KNOWN_DEAD.any { it.equals(v, ignoreCase = true) }) return DEFAULT_MODEL
        if (!isFreeModelId(v)) return DEFAULT_MODEL
        if (isNonChatId(v)) return DEFAULT_MODEL
        if (v.contains(":tee") || v.contains(":batch")) return DEFAULT_MODEL
        return v
    }

    /** Ordered list of models to try: selected model first, then the default and free backups. */
    fun planCandidates(selected: String?): List<String> {
        val out = LinkedHashSet<String>()
        out.add(sanitizeModel(selected))
        out.add(DEFAULT_MODEL)
        for (m in FALLBACK_MODELS) {
            if (isFreeModelId(m) && !isNonChatId(m)) out.add(m)
        }
        return out.toList()
    }

    /** Classifies an HTTP failure from OpenRouter. */
    fun classifyHttp(code: Int, message: String): FailKind {
        val low = message.lowercase()
        return when {
            code == 401 || code == 403 -> FailKind.AUTH
            code == 402 -> FailKind.PAYMENT
            code == 404 -> FailKind.MODEL_UNAVAILABLE
            code == 429 -> FailKind.RATE_LIMIT
            code in 400..422 && listOf(
                "not a valid model", "no endpoints", "not available", "not found",
                "no allowed providers", "blocked", "disabled", "unavailable",
                "invalid model", "moderation"
            ).any { low.contains(it) } -> FailKind.MODEL_UNAVAILABLE
            code in 500..599 -> FailKind.SERVER
            else -> FailKind.UNKNOWN
        }
    }

    /** True when another free model should be tried for this failure. */
    fun shouldFallback(kind: FailKind): Boolean = when (kind) {
        FailKind.MODEL_UNAVAILABLE, FailKind.RATE_LIMIT, FailKind.EMPTY, FailKind.SERVER -> true
        else -> false
    }

    /** True when the fallback model should replace the stored setting (dead/invalid model). */
    fun shouldPersistFallback(kind: FailKind): Boolean = kind == FailKind.MODEL_UNAVAILABLE

    /** Clear user-facing message. Never contains raw provider text or stack traces. */
    fun failureMessage(kind: FailKind): String = when (kind) {
        FailKind.AUTH -> "OpenRouter refused the key. Open Settings and check the key."
        FailKind.PAYMENT -> "This key can only use free models. Open Settings and pick a free model."
        FailKind.RATE_LIMIT -> "All free models are busy right now. Please try again in a moment."
        FailKind.MODEL_UNAVAILABLE -> "The free models are not available right now. Tap 'Load free models' in Settings and pick another one."
        FailKind.EMPTY -> "The AI sent an empty reply. Please try again."
        FailKind.NETWORK -> "Offline. I need internet for that. Please try again when you are online."
        FailKind.SERVER -> "The AI service had a problem. Please try again in a moment."
        FailKind.UNKNOWN -> "The AI reply could not be read. Please try again."
    }
}
