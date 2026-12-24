package com.eggbility.jess

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        @Volatile
        var visible: Boolean = false
            private set
    }

    private lateinit var tvTitle: TextView
    private lateinit var tvSetup: TextView
    private lateinit var tvStep: TextView
    private lateinit var etInput: EditText
    private lateinit var btnMic: Button
    private lateinit var btnSend: Button
    private lateinit var btnStop: Button
    private lateinit var btnSettings: Button
    private lateinit var scroll: ScrollView
    private lateinit var chatContainer: LinearLayout

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var busy = false
    private var commandJob: Job? = null
    private var commandToken = 0
    private var state: AssistantState = AssistantState.IDLE
    private var lastSaid = ""

    private val uiHandler = Handler(Looper.getMainLooper())
    private val resetErrorRunnable = Runnable {
        if (!busy && !listening && state == AssistantState.ERROR) setState(AssistantState.IDLE)
    }
    private val startListenRunnable = Runnable {
        if (!isFinishing && !isDestroyed) beginRecognition()
    }

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startListening()
        } else {
            reply("Microphone permission is off. Allow it in Settings, then tap Voice.")
        }
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            addAssistant("Notifications are off. The wake word alert needs notifications. You can allow them in Settings.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        setContentView(R.layout.activity_main)

        tvTitle = findViewById(R.id.tvTitle)
        tvSetup = findViewById(R.id.tvSetup)
        tvStep = findViewById(R.id.tvStep)
        etInput = findViewById(R.id.etInput)
        btnMic = findViewById(R.id.btnMic)
        btnSend = findViewById(R.id.btnSend)
        btnStop = findViewById(R.id.btnStop)
        btnSettings = findViewById(R.id.btnSettings)
        scroll = findViewById(R.id.scroll)
        chatContainer = findViewById(R.id.chatContainer)

        btnSend.setOnClickListener { submitInput() }
        btnMic.setOnClickListener { if (listening) stopListening() else startListening() }
        btnStop.setOnClickListener { stopCurrentTask() }
        btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        tvSetup.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }

        btnStop.isEnabled = false
        initTts()
        restoreChat()
        maybeAskNotifications()
    }

    private fun restoreChat() {
        val saved = ChatStore.snapshot()
        for (item in saved) {
            addBubble(item.text, item.user, record = false)
        }
        if (saved.isEmpty()) {
            addAssistant("Hi, I am ${Prefs.assistantName}. Type or say a command. For example: \"open YouTube\" or \"delete app Facebook\".")
        }
        val err = Prefs.storageError
        if (err != null) addAssistant(err)
        setState(AssistantState.IDLE)
    }

    private fun maybeAskNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted && !Prefs.notificationsAsked) {
            Prefs.notificationsAsked = true
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    try {
                        tts?.language = Locale.getDefault()
                    } catch (e: Exception) {
                    }
                    try {
                        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}

                            override fun onDone(utteranceId: String?) {
                                runOnUiThread {
                                    if (!busy && state == AssistantState.SPEAKING) setState(AssistantState.IDLE)
                                }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                runOnUiThread {
                                    if (!busy && state == AssistantState.SPEAKING) setState(AssistantState.IDLE)
                                }
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                runOnUiThread {
                                    if (!busy && state == AssistantState.SPEAKING) setState(AssistantState.IDLE)
                                }
                            }
                        })
                    } catch (e: Exception) {
                    }
                    ttsReady = true
                } else {
                    ttsReady = false
                }
            }
        } catch (e: Exception) {
            tts = null
            ttsReady = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleStartExtra()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        // Stop the wake listener first; the chat may use the microphone now.
        JessService.onAppForeground()
        refreshHeader()
        handleStartExtra()
        if (!busy && !listening && state != AssistantState.OFFLINE) setState(AssistantState.IDLE)
    }

    override fun onPause() {
        visible = false
        stopListening()
        stopSpeaking()
        uiHandler.removeCallbacks(startListenRunnable)
        uiHandler.removeCallbacks(resetErrorRunnable)
        if (!busy) setState(AssistantState.IDLE)
        JessService.onAppBackground(applicationContext)
        super.onPause()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        commandJob?.cancel()
        commandJob = null
        try {
            tts?.stop()
        } catch (e: Exception) {
        }
        try {
            tts?.shutdown()
        } catch (e: Exception) {
        }
        tts = null
        ttsReady = false
        try {
            recognizer?.destroy()
        } catch (e: Exception) {
        }
        recognizer = null
        super.onDestroy()
    }

    private fun handleStartExtra() {
        val i = intent ?: return
        if (i.getBooleanExtra("start_listening", false)) {
            i.removeExtra("start_listening")
            uiHandler.removeCallbacks(startListenRunnable)
            uiHandler.postDelayed(startListenRunnable, 350)
        }
    }

    private fun setState(newState: AssistantState, detail: String? = null) {
        state = newState
        uiHandler.removeCallbacks(resetErrorRunnable)
        tvStep.text = when {
            newState == AssistantState.EXECUTING && !detail.isNullOrBlank() -> "${newState.label}: $detail"
            else -> newState.label
        }
        if (newState == AssistantState.ERROR) {
            uiHandler.postDelayed(resetErrorRunnable, 4000)
        }
    }

    private fun refreshHeader() {
        val name = Prefs.assistantName
        tvTitle.text = name
        etInput.hint = "Type a command for $name..."
        val keyOk = Prefs.apiKey.isNotBlank()
        val accOk = JessAccessibilityService.isConnected()
        val wake = if (Prefs.wakeEnabled) "Wake on (\"${Prefs.wakePhrase}\")" else "Wake off"
        val mode = if (Prefs.mode == "watch") "Watch mode" else "Background mode"
        val ok = "\u2713"
        val bad = "\u2717"
        tvSetup.text = "Key ${if (keyOk) ok else bad}  \u00b7  Accessibility ${if (accOk) ok else bad}  \u00b7  $wake  \u00b7  $mode\nTap here to open Settings and fix setup."
    }

    // ---------------- Chat ----------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun addBubble(text: String, user: Boolean, record: Boolean = true) {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 15f
        tv.setTextColor(if (user) Color.WHITE else Color.parseColor("#111827"))
        tv.setBackgroundResource(if (user) R.drawable.bg_bubble_user else R.drawable.bg_bubble_assistant)
        val padH = dp(14)
        val padV = dp(10)
        tv.setPadding(padH, padV, padH, padV)
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.gravity = if (user) Gravity.END else Gravity.START
        lp.topMargin = dp(4)
        lp.bottomMargin = dp(4)
        if (user) lp.leftMargin = dp(48) else lp.rightMargin = dp(48)
        tv.layoutParams = lp
        chatContainer.addView(tv)
        if (record) ChatStore.add(text, user)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addUser(text: String) = addBubble(text, true)

    private fun addAssistant(text: String) {
        if (text.isBlank()) return
        addBubble(text, false)
    }

    private fun speak(text: String) {
        val t = tts
        if (t == null || !ttsReady) return
        setState(AssistantState.SPEAKING)
        try {
            t.speak(text, TextToSpeech.QUEUE_ADD, null, "didi_${System.nanoTime()}")
        } catch (e: Exception) {
            if (!busy) setState(AssistantState.IDLE)
        }
    }

    private fun stopSpeaking() {
        try {
            tts?.stop()
        } catch (e: Exception) {
        }
    }

    private fun reply(text: String) {
        addAssistant(text)
        speak(text)
    }

    // ---------------- Voice input ----------------

    private fun startListening() {
        if (busy) {
            reply("I am still working on the last command. Tap Stop to cancel it.")
            return
        }
        if (listening) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            reply("Speech recognition is not available on this phone. Please type your command.")
            return
        }
        stopSpeaking()
        // Make sure the wake listener is fully stopped before the chat uses the mic.
        JessService.onAppForeground()
        setState(AssistantState.LISTENING)
        tvStep.text = AssistantState.LISTENING.label
        uiHandler.removeCallbacks(startListenRunnable)
        uiHandler.postDelayed(startListenRunnable, 200)
    }

    private fun beginRecognition() {
        if (listening || busy || isFinishing || isDestroyed) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setState(AssistantState.IDLE)
            return
        }
        if (recognizer == null) {
            try {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this)
                recognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}

                    override fun onResults(results: Bundle?) {
                        if (!listening) return
                        listening = false
                        tvStep.text = ""
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (text.isNullOrBlank()) {
                            setState(AssistantState.ERROR)
                            reply("I did not catch that. Please try again.")
                        } else {
                            etInput.setText(text)
                            setState(AssistantState.IDLE)
                            submitInput()
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}

                    override fun onError(error: Int) {
                        if (!listening) return
                        listening = false
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                                "I did not hear anything. Tap Voice and try again."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                                "Microphone permission is off."
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                                "Speech recognition needs a network connection. You can type the command instead."
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT ->
                                "The speech service is busy. Please try again."
                            else -> "Voice input failed (code $error). You can type the command instead."
                        }
                        setState(AssistantState.ERROR)
                        reply(msg)
                    }
                })
            } catch (e: Exception) {
                recognizer = null
                setState(AssistantState.ERROR)
                reply("Voice input could not start. You can type the command instead.")
                return
            }
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Talk to ${Prefs.assistantName}")
        }
        try {
            listening = true
            setState(AssistantState.LISTENING)
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            listening = false
            setState(AssistantState.ERROR)
            reply("Voice input could not start. You can type the command instead.")
        }
    }

    private fun stopListening() {
        uiHandler.removeCallbacks(startListenRunnable)
        if (listening) {
            listening = false
            try {
                recognizer?.cancel()
            } catch (e: Exception) {
            }
            if (state == AssistantState.LISTENING) setState(AssistantState.IDLE)
        }
    }

    // ---------------- Commands ----------------

    private fun submitInput() {
        val text = etInput.text.toString().trim()
        if (text.isEmpty()) return
        if (busy) {
            Toast.makeText(this, "Still working. Tap Stop to cancel.", Toast.LENGTH_SHORT).show()
            return
        }
        etInput.setText("")
        onSubmit(text)
    }

    private fun onSubmit(text: String) {
        addUser(text)
        val del = CommandParser.parseDelete(text)
        if (del != null) {
            confirmDelete(del)
        } else {
            runCommand(text)
        }
    }

    private fun stopCurrentTask() {
        if (!busy) return
        commandToken++
        commandJob?.cancel()
        commandJob = null
        stopSpeaking()
        busy = false
        btnStop.isEnabled = false
        setState(AssistantState.IDLE)
        addAssistant("Stopped.")
    }

    private fun runCommand(command: String) {
        if (busy) return
        busy = true
        btnStop.isEnabled = true
        val token = ++commandToken
        lastSaid = ""
        stopSpeaking()
        setState(AssistantState.PROCESSING)
        commandJob = lifecycleScope.launch {
            var offline = false
            var said = ""
            try {
                val result = Agent.run(
                    applicationContext,
                    command,
                    onSay = { msg ->
                        said = if (said.isEmpty()) msg else "$said $msg"
                        lastSaid = said
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                addAssistant(msg)
                                speak(msg)
                            }
                        }
                    },
                    onStep = { label ->
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) setState(AssistantState.EXECUTING, label)
                        }
                    },
                    onError = { _ ->
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) setState(AssistantState.ERROR)
                        }
                    },
                    onOffline = {
                        offline = true
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) setState(AssistantState.OFFLINE)
                        }
                    }
                )
                if (result.isNotBlank() && result != said) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) addAssistant(result)
                    }
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    when {
                        offline -> setState(AssistantState.OFFLINE)
                        state == AssistantState.SPEAKING -> { /* TTS callback resets to Idle */ }
                        state == AssistantState.ERROR -> { /* auto resets later */ }
                        else -> setState(AssistantState.IDLE)
                    }
                }
            } catch (e: CancellationException) {
                runOnUiThread {
                    if (token == commandToken && !isFinishing && !isDestroyed && state != AssistantState.IDLE) {
                        setState(AssistantState.IDLE)
                    }
                }
                throw e
            } catch (e: Exception) {
                runOnUiThread {
                    if (token == commandToken && !isFinishing && !isDestroyed) {
                        setState(AssistantState.ERROR)
                        addAssistant("Something went wrong. Please try again.")
                    }
                }
            } finally {
                if (token == commandToken) {
                    busy = false
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            btnStop.isEnabled = false
                            if (state == AssistantState.SPEAKING && tts?.isSpeaking != true) setState(AssistantState.IDLE)
                        }
                    }
                }
            }
        }
    }

    // ---------------- Delete app (double confirmation) ----------------

    private fun confirmDelete(appName: String) {
        AlertDialog.Builder(this)
            .setTitle("Delete $appName?")
            .setMessage("This will remove the app \"$appName\" from your phone.")
            .setPositiveButton("Yes, continue") { _, _ -> confirmDeleteAgain(appName) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeleteAgain(appName: String) {
        AlertDialog.Builder(this)
            .setTitle("Are you really sure?")
            .setMessage("Delete the app \"$appName\" and its data now? This cannot be undone.")
            .setPositiveButton("Yes, delete it") { _, _ -> runDelete(appName) }
            .setNegativeButton("No, stop", null)
            .show()
    }

    private fun runDelete(appName: String) {
        if (busy) return
        busy = true
        btnStop.isEnabled = true
        val token = ++commandToken
        stopSpeaking()
        setState(AssistantState.EXECUTING, "Deleting $appName")
        commandJob = lifecycleScope.launch {
            try {
                val res = try {
                    Agent.deleteApp(applicationContext, appName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "Delete failed. Please try again."
                }
                runOnUiThread {
                    if (token == commandToken && !isFinishing && !isDestroyed) {
                        addAssistant(res)
                        speak(res)
                        if (state == AssistantState.SPEAKING && tts?.isSpeaking != true) setState(AssistantState.IDLE)
                        else if (state != AssistantState.SPEAKING) setState(AssistantState.IDLE)
                    }
                }
            } catch (e: CancellationException) {
                runOnUiThread {
                    if (token == commandToken && !isFinishing && !isDestroyed) {
                        setState(AssistantState.IDLE)
                        addAssistant("Stopped.")
                    }
                }
                throw e
            } finally {
                if (token == commandToken) {
                    busy = false
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) btnStop.isEnabled = false
                    }
                }
            }
        }
    }
}
