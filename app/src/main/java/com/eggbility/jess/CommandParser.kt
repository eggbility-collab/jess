package com.eggbility.jess

/** Local command parsing that must work without the AI. Pure Kotlin, unit tested. */
object CommandParser {
    private val deleteRegex = Regex("(?i)^\\s*(delete|remove|uninstall)\\s+(?:the\\s+)?(?:app\\s+)?(.+?)\\s*$")

    /** Returns the app name for a delete command, or null if the command is not one. */
    fun parseDelete(command: String): String? {
        val trimmed = command.trim()
        val m = deleteRegex.find(trimmed) ?: return null
        val low = trimmed.lowercase()
        if (!low.contains("app") && !low.contains("uninstall")) return null
        val name = m.groupValues[2].trim().trim('"', '\'', '.', '!', '?')
        if (name.isEmpty()) return null
        if (name.equals("app", ignoreCase = true) || name.equals("the app", ignoreCase = true)) return null
        return name
    }
}
