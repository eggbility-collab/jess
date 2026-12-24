package com.eggbility.jess

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeMatcherTest {

    @Test
    fun yoNeedsExactWord() {
        assertTrue(WakeMatcher.matches("yo", "yo", 0))
        assertTrue(WakeMatcher.matches("Yo!", "yo", 1))
        assertTrue(WakeMatcher.matches("hey yo open youtube", "yo", 2))
        assertFalse(WakeMatcher.matches("yoyo", "yo", 2))
        assertFalse(WakeMatcher.matches("yolk", "yo", 2))
        assertFalse(WakeMatcher.matches("you", "yo", 2))
        assertFalse(WakeMatcher.matches("so", "yo", 2))
    }

    @Test
    fun multiWordPhraseMatchesExactAnywhere() {
        assertTrue(WakeMatcher.matches("hey didi boi open maps", "didi boi", 0))
        assertTrue(WakeMatcher.matches("DIDI, BOI!", "didi boi", 0))
        assertFalse(WakeMatcher.matches("hello there", "didi boi", 0))
    }

    @Test
    fun longerPhraseFuzzyOnlyAtHighSensitivity() {
        assertFalse(WakeMatcher.matches("didi boy", "didi boi", 1))
        assertTrue(WakeMatcher.matches("didi boy", "didi boi", 2))
        assertFalse(WakeMatcher.matches("didi boy", "didi boi", 0))
    }

    @Test
    fun emptyInputsDoNotMatch() {
        assertFalse(WakeMatcher.matches("", "yo", 2))
        assertFalse(WakeMatcher.matches("yo", "", 2))
        assertFalse(WakeMatcher.matches("yo", "   ", 2))
    }
}
