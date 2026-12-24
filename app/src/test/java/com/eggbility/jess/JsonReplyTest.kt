package com.eggbility.jess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonReplyTest {

    @Test
    fun parsesPlainJson() {
        val r = JsonReply.parse("{\"say\":\"Opening it\",\"action\":\"open_app\",\"arg\":\"YouTube\"}")
        assertNotNull(r)
        assertEquals("Opening it", r!!.say)
        assertEquals("open_app", r.action)
        assertEquals("YouTube", r.arg)
    }

    @Test
    fun parsesFencedJsonWithTextAround() {
        val raw = "Sure, here you go:\n```json\n{\"say\":\"Hi\",\"action\":\"none\",\"arg\":\"\"}\n```\nDone."
        val r = JsonReply.parse(raw)
        assertNotNull(r)
        assertEquals("Hi", r!!.say)
        assertEquals("none", r.action)
    }

    @Test
    fun handlesBracesInsideStrings() {
        val raw = "{\"say\":\"The text is {hello}\",\"action\":\"type_text\",\"arg\":\"a } b\"}"
        val r = JsonReply.parse(raw)
        assertNotNull(r)
        assertEquals("The text is {hello}", r!!.say)
        assertEquals("a } b", r.arg)
    }

    @Test
    fun handlesNestedJsonAndUnicodeEscapes() {
        val raw = "{\"say\":\"ok \\\"quoted\\\"\",\"action\":\"none\",\"arg\":\"\",\"extra\":{\"a\":1}}"
        val r = JsonReply.parse(raw)
        assertNotNull(r)
        assertEquals("ok \"quoted\"", r!!.say)
    }

    @Test
    fun truncatedJsonReturnsNull() {
        val raw = "{\"say\":\"Opening the app now\",\"action\":\"open_"
        assertNull(JsonReply.parse(raw))
    }

    @Test
    fun plainTextWithoutJsonReturnsNull() {
        assertNull(JsonReply.parse("I cannot do that."))
        assertNull(JsonReply.parse(""))
        assertNull(JsonReply.parse("{{{{"))
    }

    @Test
    fun actionIsLowercasedAndCapped() {
        val r = JsonReply.parse("{\"say\":\"\",\"action\":\"  OPEN_APP  \",\"arg\":\"  Maps  \"}")
        assertNotNull(r)
        assertEquals("open_app", r!!.action)
        assertEquals("Maps", r.arg)
    }

    @Test
    fun controlCharactersAreRemovedAndLengthsCapped() {
        val longSay = "x".repeat(700)
        val r = JsonReply.parse("{\"say\":\"hi\\u0000there\",\"action\":\"none\",\"arg\":\"\"}")
        assertEquals("hithere", r!!.say)
        val capped = JsonReply.parse("{\"say\":\"$longSay\",\"action\":\"none\",\"arg\":\"\"}")
        assertEquals(600, capped!!.say.length)
    }

    @Test
    fun safePlainTextAllowsShortProse() {
        assertEquals("Hello, Boss.", JsonReply.safePlainText("Hello, Boss."))
        assertNull(JsonReply.safePlainText(""))
        assertNull(JsonReply.safePlainText("{\"say\":\"x\"}"))
    }

    @Test
    fun safePlainTextRejectsErrorsAndMarkup() {
        assertNull(JsonReply.safePlainText("java.lang.IllegalStateException: boom"))
        assertNull(JsonReply.safePlainText("Traceback (most recent call last):\n  at foo()"))
        assertNull(JsonReply.safePlainText("<html><body>502 Bad Gateway</body></html>"))
        assertNull(JsonReply.safePlainText("HTTP 500: internal error"))
        assertNull(JsonReply.safePlainText("x".repeat(600)))
        assertNull(JsonReply.safePlainText("Error: something failed"))
    }

    @Test
    fun looksLikeErrorTextChecks() {
        assertTrue(JsonReply.looksLikeErrorText("NullPointerException at line 4"))
        assertFalse(JsonReply.looksLikeErrorText("I opened YouTube for you."))
    }
}
