package com.eggbility.jess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsLogicTest {

    @Test
    fun defaultNameIsDidiBoi() {
        assertEquals("Didi boi", PrefsLogic.DEFAULT_ASSISTANT_NAME)
    }

    @Test
    fun oldDefaultNameMovesToDidiBoi() {
        assertEquals("Didi boi", PrefsLogic.sanitizeAssistantName("Jess"))
        assertEquals("Didi boi", PrefsLogic.sanitizeAssistantName(" jess "))
        assertEquals("Didi boi", PrefsLogic.sanitizeAssistantName(""))
        assertEquals("Didi boi", PrefsLogic.sanitizeAssistantName(null))
    }

    @Test
    fun customNameIsKept() {
        assertEquals("Jarvis", PrefsLogic.sanitizeAssistantName("Jarvis"))
        assertEquals("Boss", PrefsLogic.sanitizeAssistantName("  Boss  "))
    }

    @Test
    fun migrateLegacyKeepsOnlyKnownTypedKeys() {
        val legacy = mapOf(
            "api_key" to "sk-or-test",
            "model" to "z-ai/glm-5.3:free",
            "assistant_name" to "Jess",
            "mode" to "background",
            "wake_enabled" to true,
            "wake_phrase" to "hey didi",
            "wake_sensitivity" to 9,
            "unknown_key" to "drop me",
            "wake_enabled_bad" to "x"
        )
        val out = PrefsLogic.migrateLegacyEntries(legacy)
        assertEquals("sk-or-test", out["api_key"])
        assertEquals("z-ai/glm-5.3:free", out["model"])
        assertEquals("Jess", out["assistant_name"])
        assertEquals("background", out["mode"])
        assertEquals(true, out["wake_enabled"])
        assertEquals(2, out["wake_sensitivity"])
        assertFalse(out.containsKey("unknown_key"))
        assertFalse(out.containsKey("wake_enabled_bad"))
    }

    @Test
    fun migrateLegacyDropsWrongTypesAndNulls() {
        val legacy = mapOf(
            "api_key" to 123,
            "wake_enabled" to "yes",
            "wake_sensitivity" to "high",
            "model" to null,
            "mode" to "watch"
        )
        val out = PrefsLogic.migrateLegacyEntries(legacy)
        assertFalse(out.containsKey("api_key"))
        assertFalse(out.containsKey("wake_enabled"))
        assertFalse(out.containsKey("wake_sensitivity"))
        assertFalse(out.containsKey("model"))
        assertEquals("watch", out["mode"])
    }

    @Test
    fun legacyFileIsDeletedOnlyAfterSuccessfulMigration() {
        assertTrue(PrefsLogic.shouldDeleteLegacyFile(hasLegacy = true, migratedAllOk = true))
        assertFalse(PrefsLogic.shouldDeleteLegacyFile(hasLegacy = true, migratedAllOk = false))
        assertFalse(PrefsLogic.shouldDeleteLegacyFile(hasLegacy = false, migratedAllOk = true))
    }

    @Test
    fun modeAndSensitivityAreSanitized() {
        assertEquals("background", PrefsLogic.sanitizeMode("background"))
        assertEquals("watch", PrefsLogic.sanitizeMode("other"))
        assertEquals("watch", PrefsLogic.sanitizeMode(null))
        assertEquals(0, PrefsLogic.sanitizeSensitivity(-3))
        assertEquals(2, PrefsLogic.sanitizeSensitivity(5))
        assertEquals(1, PrefsLogic.sanitizeSensitivity(1))
    }
}
