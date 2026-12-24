package com.eggbility.jess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {

    @Test
    fun defaultModelIsGlmFree() {
        assertEquals("z-ai/glm-5.3:free", Models.DEFAULT_MODEL)
    }

    @Test
    fun sanitizeMovesDeadOldDefaultToNewDefault() {
        assertEquals(Models.DEFAULT_MODEL, Models.sanitizeModel("meta-llama/llama-3.3-70b-instruct:free"))
        assertEquals(Models.DEFAULT_MODEL, Models.sanitizeModel("META-LLAMA/LLAMA-3.3-70B-INSTRUCT:FREE"))
    }

    @Test
    fun sanitizeMovesBlankAndPaidModelsToDefault() {
        assertEquals(Models.DEFAULT_MODEL, Models.sanitizeModel(null))
        assertEquals(Models.DEFAULT_MODEL, Models.sanitizeModel(""))
        assertEquals(Models.DEFAULT_MODEL, Models.sanitizeModel("z-ai/glm-5.3"))
        assertEquals(Models.DEFAULT_MODEL, Models.sanitizeModel("openai/gpt-4o"))
    }

    @Test
    fun sanitizeMovesNonChatFreeModelsToDefault() {
        assertEquals(Models.DEFAULT_MODEL, Models.sanitizeModel("google/lyria-4"))
        assertEquals(Models.DEFAULT_MODEL, Models.sanitizeModel("some/model:free:tee"))
        assertEquals(Models.DEFAULT_MODEL, Models.sanitizeModel("some/model:free:batch"))
    }

    @Test
    fun sanitizeKeepsFreeChatModels() {
        assertEquals("nvidia/nemotron-3.5-lightning:free", Models.sanitizeModel("nvidia/nemotron-3.5-lightning:free"))
        assertEquals("google/gemma-4-31b-it:free", Models.sanitizeModel(" google/gemma-4-31b-it:free "))
        assertEquals("openrouter/free", Models.sanitizeModel("openrouter/free"))
        assertEquals("custom/chat:free", Models.sanitizeModel("custom/chat:free"))
    }

    @Test
    fun planStartsWithSelectedThenDefaultAndBackups() {
        val plan = Models.planCandidates(Models.DEFAULT_MODEL)
        assertEquals(Models.DEFAULT_MODEL, plan.first())
        assertTrue(plan.containsAll(listOf(
            "nvidia/nemotron-3.5-lightning:free",
            "google/gemma-4-31b-it:free",
            "particle-ai/particle-1:free"
        )))
        assertEquals(plan.size, plan.distinct().size)
    }

    @Test
    fun planForCustomModelIncludesDefaultAndBackups() {
        val plan = Models.planCandidates("custom/chat:free")
        assertEquals("custom/chat:free", plan[0])
        assertEquals(Models.DEFAULT_MODEL, plan[1])
        assertTrue(plan.contains("particle-ai/particle-1:free"))
    }

    @Test
    fun planForDeadModelStartsAtDefault() {
        val plan = Models.planCandidates("meta-llama/llama-3.3-70b-instruct:free")
        assertEquals(Models.DEFAULT_MODEL, plan.first())
    }

    @Test
    fun classifyHttpCodes() {
        assertEquals(FailKind.AUTH, Models.classifyHttp(401, "User not found"))
        assertEquals(FailKind.AUTH, Models.classifyHttp(403, "forbidden"))
        assertEquals(FailKind.PAYMENT, Models.classifyHttp(402, "insufficient credits"))
        assertEquals(FailKind.MODEL_UNAVAILABLE, Models.classifyHttp(404, "No endpoints found"))
        assertEquals(FailKind.RATE_LIMIT, Models.classifyHttp(429, "rate limited"))
        assertEquals(FailKind.SERVER, Models.classifyHttp(502, "bad gateway"))
        assertEquals(FailKind.UNKNOWN, Models.classifyHttp(400, "bad request"))
    }

    @Test
    fun classifyBlockedOrInvalidModelMessage() {
        assertEquals(FailKind.MODEL_UNAVAILABLE, Models.classifyHttp(400, "not a valid model ID"))
        assertEquals(FailKind.MODEL_UNAVAILABLE, Models.classifyHttp(400, "Model is blocked"))
        assertEquals(FailKind.MODEL_UNAVAILABLE, Models.classifyHttp(400, "No allowed providers"))
        assertEquals(FailKind.MODEL_UNAVAILABLE, Models.classifyHttp(422, "Moderation flag"))
    }

    @Test
    fun fallbackTriggers() {
        assertTrue(Models.shouldFallback(FailKind.MODEL_UNAVAILABLE))
        assertTrue(Models.shouldFallback(FailKind.RATE_LIMIT))
        assertTrue(Models.shouldFallback(FailKind.EMPTY))
        assertTrue(Models.shouldFallback(FailKind.SERVER))
        assertFalse(Models.shouldFallback(FailKind.AUTH))
        assertFalse(Models.shouldFallback(FailKind.PAYMENT))
        assertFalse(Models.shouldFallback(FailKind.NETWORK))
        assertFalse(Models.shouldFallback(FailKind.UNKNOWN))
    }

    @Test
    fun persistOnlyOnDeadModel() {
        assertTrue(Models.shouldPersistFallback(FailKind.MODEL_UNAVAILABLE))
        assertFalse(Models.shouldPersistFallback(FailKind.RATE_LIMIT))
        assertFalse(Models.shouldPersistFallback(FailKind.EMPTY))
    }

    @Test
    fun failureMessagesAreClearAndSafe() {
        assertTrue(Models.failureMessage(FailKind.NETWORK).contains("Offline"))
        assertTrue(Models.failureMessage(FailKind.AUTH).contains("key"))
        assertTrue(Models.failureMessage(FailKind.RATE_LIMIT).contains("busy"))
        for (kind in FailKind.values()) {
            val msg = Models.failureMessage(kind)
            assertTrue(msg.isNotBlank())
            assertFalse(msg.contains("Exception"))
            assertFalse(msg.contains("HTTP "))
        }
    }

    @Test
    fun chatCapabilityFiltersAudioOutput() {
        assertTrue(Models.isChatCapable("z-ai/glm-5.3:free", listOf("text"), "text->text"))
        assertTrue(Models.isChatCapable("google/gemma-4-31b-it:free", listOf("text"), "text+image+video->text"))
        assertFalse(Models.isChatCapable("google/lyria-4", listOf("text", "audio"), "text+audio->text+audio"))
        assertFalse(Models.isChatCapable("google/lyria-4", null, "text->text"))
        assertFalse(Models.isChatCapable("some/audio-model", listOf("audio"), null))
        assertTrue(Models.isChatCapable("x/y:free", null, "text->text"))
        assertTrue(Models.isChatCapable("x/y:free", null, null))
    }

    @Test
    fun teeAndBatchAreNotChat() {
        assertFalse(Models.isChatCapable("z-ai/glm-5.3-flash:tee", null, "text->text"))
        assertFalse(Models.isChatCapable("z-ai/glm-5.3:batch", null, "text->text"))
    }
}
