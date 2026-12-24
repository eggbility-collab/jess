package com.eggbility.jess

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The brain loop: sends the command to OpenRouter, gets one action at a time,
 * performs it with the accessibility service, and feeds the screen back.
 */
object Agent {

    private data class StepResult(val ok: Boolean, val message: String)

    private val deleteRegex = Regex("(?i)^\\s*(delete|remove|uninstall)\\s+(?:the\\s+)?(?:app\\s+)?(.+?)\\s*$")

    /** Returns the app name if the command is a delete-app request, else null. */
    fun parseDelete(command: String): String? {
        val trimmed = command.trim()
        val m = deleteRegex.find(trimmed) ?: return null
        val low = trimmed.lowercase()
        if (!low.contains("app") && !low.contains("uninstall")) return null
        val name = m.groupValues[2].trim().trim('"', '\'', '.', '!', '?')
        return name.takeIf { it.isNotEmpty() }
    }

    private fun systemPrompt(name: String, watch: Boolean): String {
        val modeText = if (watch) {
            "Watch mode is ON: the user sees each step on screen. You may add short step hints."
        } else {
            "Background mode is ON: do not add extra chatter."
        }
        return """
You are $name, a helpful phone assistant inside an Android app. You control the phone one small step at a time.
Reply with ONLY one JSON object and nothing else. No markdown, no code fences.
Format: {"say": "...", "action": "...", "arg": "..."}
- "say": a short sentence shown and spoken to the user. Can be empty.
- "action": exactly one of: none, open_app, type_text, click_text, long_press, find_setting, scroll_down, scroll_up, back, home, recents, wait.
- "arg": the app name for open_app; the text for type_text; the label of the button, menu or field for click_text; the label to hold for long_press; the setting name for find_setting (it searches the screen and scrolls); milliseconds for wait.
Rules:
1. One action per reply. After each action you get an Observation with the current screen text. Then choose the next action, or use action "none" when done.
2. Labels come from the screen text. Use the exact visible words.
3. To write in a field, first use click_text with the field's hint or label to focus it, then type_text. If the field is already focused (marked [focused]) you can type_text directly.
4. To send a message: open the chat with the contact, click_text the message box, type_text the message, then click_text the send button label (for example "Send"). If you cannot find a send button, tell the user to tap send.
5. To change or find a setting inside an app, use find_setting with the setting name.
6. Never delete an app yourself. If the user asks to delete an app, use action "none" and say that they must type "delete app <name>" so the double confirmation can run.
7. If a step fails, read the observation and try a different label or approach. If it still fails, say clearly what failed.
8. Answer normally with action "none" when no phone action is needed.
$modeText
""".trim()
    }

    private fun extractJson(raw: String): JSONObject? {
        var s = raw.trim()
        if (s.startsWith("```")) {
            s = s.removePrefix("```json").removePrefix("```").trim()
            val end = s.lastIndexOf("```")
            if (end >= 0) s = s.substring(0, end).trim()
        }
        val start = s.indexOf('{')
        val end = s.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            JSONObject(s.substring(start, end + 1))
        } catch (e: Exception) {
            null
        }
    }

    private fun friendlyError(e: Exception): String {
        val m = e.message ?: "unknown error"
        val low = m.lowercase()
        return when {
            low.contains("401") || low.contains("user not found") || low.contains("no auth") ->
                "OpenRouter refused the key. Open Settings and check the key."
            low.contains("402") || low.contains("insufficient") ->
                "This model is not free for this key. Pick another free model in Settings."
            low.contains("429") ->
                "The model is busy or rate limited. Wait a little, or pick another free model in Settings."
            low.contains("404") || low.contains("not a valid model") || low.contains("no endpoints") ->
                "The model is not available. Tap 'Load free models' in Settings and pick another one."
            else -> "I could not reach OpenRouter: $m"
        }
    }

    private fun stepLabel(action: String, arg: String): String = when (action) {
        "open_app" -> "Open $arg"
        "type_text" -> "Type \"$arg\""
        "click_text" -> "Tap \"$arg\""
        "long_press" -> "Long-press \"$arg\""
        "find_setting" -> "Find setting \"$arg\""
        "scroll_down" -> "Scroll down"
        "scroll_up" -> "Scroll up"
        "back" -> "Go back"
        "home" -> "Go home"
        "recents" -> "Open recent apps"
        "wait" -> "Wait"
        else -> action
    }

    private suspend fun perform(ctx: Context, action: String, arg: String, watch: Boolean): StepResult {
        val acc = JessAccessibilityService.instance
        if (watch) {
            acc?.showHud(stepLabel(action, arg))
        }
        if (action == "open_app") {
            if (arg.isBlank()) return StepResult(false, "No app name was given.")
            val ok = AppLauncher.open(ctx, arg)
            if (!ok) return StepResult(false, "App '$arg' was not found on this phone.")
            delay(900)
            return StepResult(true, "Opened $arg.")
        }
        if (action == "wait") {
            delay((arg.toLongOrNull() ?: 600L).coerceIn(200L, 3000L))
            return StepResult(true, "Waited.")
        }
        if (acc == null) {
            return StepResult(false, "Accessibility is off. Turn on accessibility for the assistant in Settings > Accessibility.")
        }
        val ok: Boolean = when (action) {
            "type_text" -> {
                if (arg.isEmpty()) return StepResult(false, "No text was given.")
                acc.typeText(arg)
            }
            "click_text" -> {
                if (arg.isBlank()) return StepResult(false, "No label was given.")
                acc.clickByText(arg)
            }
            "long_press" -> {
                if (arg.isBlank()) return StepResult(false, "No label was given.")
                acc.longPressByText(arg)
            }
            "find_setting" -> {
                if (arg.isBlank()) return StepResult(false, "No setting name was given.")
                var found = acc.clickByText(arg)
                var tries = 0
                while (!found && tries < 4) {
                    if (!acc.scroll(true)) break
                    delay(500)
                    found = acc.clickByText(arg)
                    tries++
                }
                found
            }
            "scroll_down" -> acc.scroll(true)
            "scroll_up" -> acc.scroll(false)
            "back" -> acc.globalBack()
            "home" -> acc.globalHome()
            "recents" -> acc.globalRecents()
            else -> return StepResult(false, "Unknown action '$action'.")
        }
        if (action == "find_setting" && !ok) {
            return StepResult(false, "Setting '$arg' was not found on the screen.")
        }
        if (action == "click_text" && !ok) {
            return StepResult(false, "No element labeled '$arg' was found on the screen.")
        }
        if (action == "long_press" && !ok) {
            return StepResult(false, "No element labeled '$arg' was found to long-press.")
        }
        if (action == "type_text" && !ok) {
            return StepResult(false, "No text field was focused to type into.")
        }
        delay(350)
        return if (ok) StepResult(true, "Done: ${stepLabel(action, arg)}.") else StepResult(false, "Step failed: ${stepLabel(action, arg)}.")
    }

    /**
     * Runs one user command. Calls [onSay] with sentences to show/speak and
     * [onStep] with step labels. Returns the full reply text.
     */
    suspend fun run(
        ctx: Context,
        command: String,
        onSay: (String) -> Unit,
        onStep: (String) -> Unit
    ): String = withContext(Dispatchers.Default) {
        val key = Prefs.apiKey
        if (key.isBlank()) {
            return@withContext "I need an OpenRouter key first. Open Settings, paste your key, and tap Save."
        }
        val name = Prefs.assistantName
        val watch = Prefs.mode == "watch"
        val messages = ArrayList<OpenRouter.Message>()
        messages.add(OpenRouter.Message("system", systemPrompt(name, watch)))
        messages.add(OpenRouter.Message("user", command))

        val said = StringBuilder()
        var failures = 0
        for (step in 0 until 8) {
            val raw = try {
                OpenRouter.chat(key, Prefs.model, messages)
            } catch (e: Exception) {
                val msg = friendlyError(e)
                onSay(msg)
                return@withContext if (said.isEmpty()) msg else "$said $msg"
            }
            messages.add(OpenRouter.Message("assistant", raw))
            val obj = extractJson(raw)
            val say = obj?.optString("say")?.trim().orEmpty()
            val action = obj?.optString("action")?.trim()?.lowercase().orEmpty()
            val arg = obj?.optString("arg")?.trim().orEmpty()

            if (say.isNotEmpty()) {
                if (said.isNotEmpty()) said.append(" ")
                said.append(say)
                onSay(say)
            }
            if (obj == null) {
                if (say.isEmpty()) {
                    val plain = raw.trim()
                    if (said.isNotEmpty()) said.append(" ")
                    said.append(plain)
                    onSay(plain)
                }
                break
            }
            if (action.isEmpty() || action == "none" || action == "done") break

            onStep(stepLabel(action, arg))
            val result = perform(ctx, action, arg, watch)
            if (result.ok) failures = 0 else failures++

            val screen = withContext(Dispatchers.Main) {
                val a = JessAccessibilityService.instance
                if (a == null) "" to emptyList() else a.describeScreen()
            }
            val screenText = if (screen.second.isEmpty()) "(no screen text available)" else screen.second.joinToString("\n")
            messages.add(
                OpenRouter.Message(
                    "user",
                    "Observation: ${result.message}\nCurrent screen (${screen.first}):\n$screenText"
                )
            )
            if (failures >= 2) {
                val msg = "I stopped because steps kept failing. Last problem: ${result.message}"
                if (said.isNotEmpty()) said.append(" ")
                said.append(msg)
                onSay(msg)
                break
            }
        }
        val out = said.toString().trim()
        if (out.isEmpty()) "I could not finish that. Try a simpler command." else out
    }

    /**
     * Runs the delete-app flow after the two confirmations.
     * Opens the app info screen and lets accessibility tap Uninstall (and OK).
     */
    suspend fun deleteApp(ctx: Context, appName: String): String = withContext(Dispatchers.Main) {
        val pkg = AppLauncher.findPackage(ctx, appName)
            ?: return@withContext "I could not find an app named \"$appName\"."
        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(i)
        } catch (e: Exception) {
            return@withContext "I could not open the app info for \"$appName\": ${e.message}"
        }
        val acc = JessAccessibilityService.instance
        if (acc == null) {
            return@withContext "I opened the app info for $appName. Accessibility is off, so please tap Uninstall yourself."
        }
        delay(1800)
        var tapped = acc.clickByText("Uninstall")
        if (!tapped) tapped = acc.clickByText("UNINSTALL")
        if (!tapped) tapped = acc.clickByText("Remove")
        if (!tapped) {
            return@withContext "I opened the app info for $appName, but I could not find the Uninstall button. Please tap it yourself."
        }
        delay(1800)
        acc.clickByText("OK")
        return@withContext "I opened the app info for $appName and tapped Uninstall. If Android asks you, tap OK to finish."
    }
}
