package com.eggbility.jess

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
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
    private lateinit var btnSettings: Button
    private lateinit var scroll: ScrollView
    private lateinit var chatContainer: LinearLayout

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var busy = false
    private var lastSaid = ""

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startListening()
        } else {
            addAssistant("Microphone permission is off. Allow it in Settings, then tap Voice.")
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
        btnSettings = findViewById(R.id.btnSettings)
        scroll = findViewById(R.id.scroll)
        chatContainer = findViewById(R.id.chatContainer)

        btnSend.setOnClickListener { submitInput() }
        btnMic.setOnClickListener { startListening() }
        btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        tvSetup.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }

        initTts()
        addAssistant("Hi, I am ${Prefs.assistantName}. Type or say a command. For example: \"open YouTube\" or \"delete app Facebook\".")
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    try {
                        tts?.language = Locale.getDefault()
                    } catch (e: Exception) {
                    }
                    ttsReady = true
                }
            }
        } catch (e: Exception) {
            tts = null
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
        JessService.onAppForeground()
        refreshHeader()
        handleStartExtra()
    }

    override fun onPause() {
        visible = false
        JessService.onAppBackground(applicationContext)
        if (listening) {
            listening = false
            try {
                recognizer?.cancel()
            } catch (e: Exception) {
            }
            tvStep.text = ""
        }
        super.onPause()
    }

    override fun onDestroy() {
        try {
            tts?.shutdown()
        } catch (e: Exception) {
        }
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
            etInput.postDelayed({ startListening() }, 350)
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
        tvSetup.text = "Key ${if (keyOk) ok else bad}  \u00B7  Accessibility ${if (accOk) ok else bad}  \u00B7  $wake  \u00B7  $mode\nTap here to open Settings and fix setup."
    }

    // ---------------- Chat ----------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun addBubble(text: String, user: Boolean) {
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
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addUser(text: String) = addBubble(text, true)

    private fun addAssistant(text: String) {
        if (text.isBlank()) return
        addBubble(text, false)
    }

    private fun speak(text: String) {
        val t = tts
        if (t != null && ttsReady) {
            try {
                t.speak(text, TextToSpeech.QUEUE_ADD, null, "jess_reply")
            } catch (e: Exception) {
            }
        }
    }

    private fun reply(text: String) {
        addAssistant(text)
        speak(text)
    }

    // ---------------- Voice input ----------------

    private fun startListening() {
        if (busy) {
            reply("I am still working on the last command.")
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            reply("Speech recognition is not available on this phone. Please type your command.")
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
                        listening = false
                        tvStep.text = ""
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (text.isNullOrBlank()) {
                            reply("I did not catch that. Please try again.")
                        } else {
                            etInput.setText(text)
                            submitInput()
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}

                    override fun onError(error: Int) {
                        listening = false
                        tvStep.text = ""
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
                        reply(msg)
                    }
                })
            } catch (e: Exception) {
                recognizer = null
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
            recognizer?.cancel()
            listening = true
            tvStep.text = "Listening..."
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            listening = false
            tvStep.text = ""
            reply("Voice input could not start: ${e.message}")
        }
    }

    // ---------------- Commands ----------------

    private fun submitInput() {
        val text = etInput.text.toString().trim()
        if (text.isEmpty() || busy) return
        etInput.setText("")
        onSubmit(text)
    }

    private fun onSubmit(text: String) {
        addUser(text)
        val del = Agent.parseDelete(text)
        if (del != null) {
            confirmDelete(del)
        } else {
            runCommand(text)
        }
    }

    private fun runCommand(command: String) {
        busy = true
        lastSaid = ""
        tvStep.text = "Working..."
        lifecycleScope.launch {
            try {
                val result = Agent.run(
                    applicationContext,
                    command,
                    onSay = { msg ->
                        lastSaid = if (lastSaid.isEmpty()) msg else "$lastSaid $msg"
                        runOnUiThread {
                            addAssistant(msg)
                            speak(msg)
                        }
                    },
                    onStep = { label ->
                        runOnUiThread { tvStep.text = "Step: $label" }
                    }
                )
                if (result.isNotBlank() && result != lastSaid) {
                    addAssistant(result)
                    speak(result)
                }
                tvStep.text = ""
            } catch (e: Exception) {
                reply("Something went wrong: ${e.message ?: "unknown error"}")
                tvStep.text = ""
            } finally {
                busy = false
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
        busy = true
        tvStep.text = "Deleting $appName..."
        lifecycleScope.launch {
            val res = try {
                Agent.deleteApp(applicationContext, appName)
            } catch (e: Exception) {
                "Delete failed: ${e.message ?: "unknown error"}"
            }
            tvStep.text = ""
            reply(res)
            busy = false
        }
    }
}
