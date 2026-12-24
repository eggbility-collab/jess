package com.eggbility.jess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommandParserTest {

    @Test
    fun parsesDeleteAppCommands() {
        assertEquals("Facebook", CommandParser.parseDelete("delete app Facebook"))
        assertEquals("Facebook", CommandParser.parseDelete("Delete the app Facebook!"))
        assertEquals("WhatsApp", CommandParser.parseDelete("remove app WhatsApp"))
        assertEquals("YouTube", CommandParser.parseDelete("uninstall YouTube"))
        assertEquals("Instagram", CommandParser.parseDelete("uninstall app Instagram"))
        assertEquals("Play Store", CommandParser.parseDelete("delete app \"Play Store\""))
    }

    @Test
    fun rejectsCommandWithoutAppName() {
        assertNull(CommandParser.parseDelete("delete app"))
        assertNull(CommandParser.parseDelete("delete the app"))
        assertNull(CommandParser.parseDelete("uninstall"))
    }

    @Test
    fun rejectsNonDeleteCommands() {
        assertNull(CommandParser.parseDelete("delete Facebook"))
        assertNull(CommandParser.parseDelete("remove this message"))
        assertNull(CommandParser.parseDelete("open YouTube"))
        assertNull(CommandParser.parseDelete(""))
    }

    @Test
    fun agentDelegatesToParser() {
        assertEquals("Facebook", Agent.parseDelete("delete app Facebook"))
        assertNull(Agent.parseDelete("hello"))
    }
}
