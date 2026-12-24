package com.eggbility.jess

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * The "brain loop": sends the command to OpenRouter, gets one action at a time,
 * performs it with the accessibility service, and feeds the screen back.
 */
object Agent {

    private const val MAX_STEPS = 8

    private data class StepResult(val ok: Boolean, val message: String)

    private val ALLOWED_ACTIONS = setOf(
        "none", "open_app", "type_text", "click_text", "long_press", "find_setting",
        "scroll_down", "scroll_up", "back", "home", "recents", "wait"
    )

    /** Returns the app name if the command is a delete-app request, else null. */
    fun parseDelete(command: String): String? = CommandParser.parseDelete(command)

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
3. To write in a field, first use click_text with the field's hint or label to focus it, then type_text. type_text adds the text to the end of what is already in the field. If the field is empty it just sets the text.
4. To send a message: open the chat with the contact, click_text the message box, type_text the message, then click_text the send button label (for example "Send"). If you cannot find a send button, tell the user to tap send.
5. To change or find a setting inside an app, use find_setting with the setting name.
6. Never delete an app yourself. If the user asks to delete an app, use action "none" and say that they must type "delete app <name>" so the double confirmation can run.
7. Never repeat the exact same action and arg twice in a row. If a step fails, read the observation and try a different label or approach. If it still fails, say clearly what failed.
8. Answer normally with action "none" when no phone action is needed.
$modeText
""".trim()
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

    /**
     * Tries the selected model, then the default and the free backups, for one AI call.
     * Returns the reply and the model that produced it.
     */
    private suspend fun chatWithFallback(
        key: String,
        preferred: String,
        messages: List<OpenRouter.Message>
    ): Pair<String, String> {
        val candidates = Models.planCandidates(preferred)
        var firstKind: FailKind? = null
        var lastError: OpenRouterException? = null
        for ((index, model) in candidates.withIndex()) {
            try {
                val reply = OpenRouter.chat(key, model, messages)
                if (index > 0 && firstKind != null && Models.shouldPersistFallback(firstKind)) {
                    Prefs.model = model
                }
                return reply to model
            } catch (e: CancellationException) {
                throw e
            } catch (e: OpenRouterException) {
                if (index == 0) firstKind = e.kind
                lastError = e
                if (!Models.shouldFallback(e.kind)) throw e
            }
        }
        throw lastError ?: OpenRouterException(FailKind.UNKNOWN, null, "no models")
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
                    coroutineContext.ensureActive()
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
            return StepResult(false, "The text could not be typed into a field.")
        }
        delay(350)
        return if (ok) StepResult(true, "Done: ${stepLabel(action, arg)}.") else StepResult(false, "Step failed: ${stepLabel(action, arg)}.")
    }

    /**
     * Runs one user command. Calls [onSay] with sentences to show/speak, [onStep] with step labels,
     * [onError] when the command ends in failure, and [onOffline] when the network is not available.
     * Returns the full reply text.
     */
    suspend fun run(
        ctx: Context,
        command: String,
        onSay: (String) -> Unit,
        onStep: (String) -> Unit,
        onError: (String) -> Unit = {},
        onOffline: () -> Unit = {}
    ): String = withContext(Dispatchers.Default) {
        val key = Prefs.apiKey
        if (key.isBlank()) {
            val msg = "I need an OpenRouter key first. Open Settings, paste your key, and tap Save."
            onError(msg)
            return@withContext msg
        }
        val name = Prefs.assistantName
        val watch = Prefs.mode == "watch"
        val messages = ArrayList<OpenRouter.Message>()
        messages.add(OpenRouter.Message("system", systemPrompt(name, watch)))
        messages.add(OpenRouter.Message("user", command))

        val said = StringBuilder()
        fun addSay(msg: String) {
            val clean = JsonReply.clean(msg, 900)
            if (clean.isBlank()) return
            if (said.isNotEmpty()) said.append(" ")
            said.append(clean)
            onSay(clean)
        }
        fun finishFailure(kind: FailKind): String {
            val msg = Models.failureMessage(kind)
            if (kind == FailKind.NETWORK) onOffline()
            onError(msg)
            addSay(msg)
            return said.toString().trim()
        }

        var activeModel = Models.sanitizeModel(Prefs.model)
        var failures = 0
        var lastStep: String? = null
        var finished = false

        for (step in 0 until MAX_STEPS) {
            coroutineContext.ensureActive()
            var raw = try {
                val (reply, used) = chatWithFallback(key, activeModel, messages)
                activeModel = used
                reply
            } catch (e: CancellationException) {
                throw e
            } catch (e: OpenRouterException) {
                return@withContext finishFailure(e.kind)
            }
            messages.add(OpenRouter.Message("assistant", raw))
            var reply = JsonReply.parse(raw)
            if (reply == null) {
                // One repair attempt with a short format reminder.
                coroutineContext.ensureActive()
                messages.add(OpenRouter.Message("user", JsonReply.REPAIR_PROMPT))
                raw = try {
                    val (fixed, used) = chatWithFallback(key, activeModel, messages)
                    activeModel = used
                    fixed
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OpenRouterException) {
                    return@withContext finishFailure(e.kind)
                }
                messages.add(OpenRouter.Message("assistant", raw))
                reply = JsonReply.parse(raw)
            }
            if (reply == null) {
                val plain = JsonReply.safePlainText(raw)
                if (plain != null) {
                    addSay(plain)
                    finished = true
                    break
                }
                return@withContext finishFailure(FailKind.UNKNOWN)
            }
            if (reply.say.isNotEmpty()) addSay(reply.say)
            val action = reply.action
            if (action.isEmpty() || action == "none" || action == "done") {
                finished = true
                break
            }
            if (action !in ALLOWED_ACTIONS) {
                failures++
                messages.add(
                    OpenRouter.Message(
                        "user",
                        "Observation: Unknown action '$action'. Use one of: ${ALLOWED_ACTIONS.joinToString(", ")}."
                    )
                )
                if (failures >= 2) {
                    val msg = "I stopped because the AI gave unknown actions."
                    onError(msg)
                    addSay(msg)
                    finished = true
                    break
                }
                continue
            }
            val stepKey = "$action|${reply.arg}"
            if (stepKey == lastStep) {
                failures++
                messages.add(
                    OpenRouter.Message(
                        "user",
                        "Observation: You already tried that exact step. Choose a different action or finish with action none."
                    )
                )
                if (failures >= 2) {
                    val msg = "I stopped because the same step was about to repeat."
                    onError(msg)
                    addSay(msg)
                    finished = true
                    break
                }
                continue
            }
            lastStep = stepKey
            onStep(stepLabel(action, reply.arg))
            coroutineContext.ensureActive()
            val result = perform(ctx, action, reply.arg, watch)
            coroutineContext.ensureActive()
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
                onError(msg)
                addSay(msg)
                finished = true
                break
            }
        }
        if (!finished) {
            addSay("I stopped after $MAX_STEPS steps to stay safe. Tell me to continue if you want more.")
        }
        val out = said.toString().trim()
        if (out.isEmpty()) {
            onError("empty result")
            "I could not finish that. Try a simpler command."
        } else {
            out
        }
    }

    private fun isInstalled(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (e: Exception) {
        false
    }

    private suspend fun waitUntilRemoved(ctx: Context, pkg: String, attempts: Int, delayMs: Long): Boolean {
        repeat(attempts) {
            if (!isInstalled(ctx, pkg)) return true
            delay(delayMs)
        }
        return !isInstalled(ctx, pkg)
    }

    /**
     * Runs the delete-app flow after the two confirmations.
     * Opens the app info screen, lets accessibility tap Uninstall and the confirm button,
     * then checks that the app is really gone.
     */
    suspend fun deleteApp(ctx: Context, appName: String): String = withContext(Dispatchers.Default) {
        val pkg = AppLauncher.findPackage(ctx, appName)
            ?: return@withContext "I could not find an app named \"$appName\"."
        if (pkg == ctx.packageName) {
            return@withContext "I cannot delete myself."
        }
        if (!isInstalled(ctx, pkg)) {
            return@withContext "$appName is not installed."
        }
        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(i)
        } catch (e: Exception) {
            return@withContext "I could not open the app info for \"$appName\"."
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
        delay(1500)
        for (label in listOf("OK", "Uninstall", "UNINSTALL", "Remove", "Confirm")) {
            if (!isInstalled(ctx, pkg)) break
            if (acc.clickByText(label)) {
                delay(800)
                break
            }
        }
        val removed = waitUntilRemoved(ctx, pkg, attempts = 5, delayMs = 700)
        if (removed) {
            "Uninstalled $appName."
        } else {
            "I could not finish removing $appName. Please tap Uninstall and OK yourself."
        }
    }
}
