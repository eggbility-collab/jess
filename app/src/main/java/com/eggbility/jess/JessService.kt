package com.eggbility.jess

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * One foreground service that:
 *  - listens for the wake phrase with the phone's speech recognizer (when enabled and the app is not visible), and
 *  - shows the floating bubble while the app is in the background (when wake is enabled).
 *
 * The wake listener is fully stopped while the chat screen is visible, so only one microphone
 * session runs at a time.
 */
class JessService : Service() {

    companion object {
        private const val CH_SERVICE = "jess_service"
        private const val CH_WAKE = "jess_wake"
        private const val NOTIF_ID = 1
        private const val WAKE_NOTIF_ID = 2

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var appVisible: Boolean = false

        @Volatile
        var instance: JessService? = null
            private set

        /** Non-null when the last foreground start failed. Shown in Settings. */
        @Volatile
        var startError: String? = null
            private set

        fun start(ctx: Context) {
            try {
                val i = Intent(ctx, JessService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) {
                startError = "Could not start the background service."
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, JessService::class.java))
            } catch (e: Exception) {
            }
        }

        /** Restarts the service if the wake phrase feature is on; stops it otherwise. */
        fun restart(ctx: Context) {
            stop(ctx)
            if (Prefs.wakeEnabled) start(ctx)
        }

        /** Called from the chat screen onResume: stops the wake listener before the chat uses the mic. */
        fun onAppForeground() {
            appVisible = true
            val inst = instance
            if (inst != null) {
                inst.runOnMain { inst.sync() }
                inst.updateBubble()
            }
        }

        /** Called from the chat screen onPause: the chat session has ended, wake may resume. */
        fun onAppBackground(ctx: Context) {
            appVisible = false
            val inst = instance
            if (Prefs.wakeEnabled) {
                if (inst != null) {
                    inst.runOnMain { inst.sync() }
                    start(ctx)
                } else {
                    start(ctx)
                }
            } else {
                inst?.runOnMain { inst.sync() }
            }
            inst?.updateBubble()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var wakeActive = false
    private var listeningNow = false
    private var lastTrigger = 0L
    private var failStreak = 0

    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var screenOnReceiver: BroadcastReceiver? = null

    private val restartRunnable = Runnable {
        if (wakeActive && !appVisible) startRecognition()
    }

    private val resumeFallbackRunnable = Runnable {
        if (!appVisible && Prefs.wakeEnabled && micGranted() && !wakeActive) {
            wakeActive = true
            failStreak = 0
            mainHandler.removeCallbacks(restartRunnable)
            ensureRecognizer()
            startRecognition()
        }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onError(error: Int) {
            listeningNow = false
            if (!wakeActive || appVisible) return
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                stopWake()
                updateNotification()
                return
            }
            failStreak++
            val base = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 600L
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> 5000L
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> 1500L
                else -> 1000L
            }
            scheduleRestart(base)
        }

        override fun onResults(results: Bundle?) {
            listeningNow = false
            if (!wakeActive || appVisible) return
            failStreak = 0
            handleResults(results)
            if (wakeActive && !appVisible) scheduleRestart(300)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (wakeActive && !appVisible) handleResults(partialResults)
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        running = true
        createChannels()
        registerScreenOnReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        runOnMain { sync() }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        wakeActive = false
        running = false
        instance = null
        mainHandler.removeCallbacksAndMessages(null)
        unregisterScreenOnReceiver()
        try {
            recognizer?.cancel()
        } catch (e: Exception) {
        }
        destroyRecognizer()
        removeBubble()
        super.onDestroy()
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun micGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun isScreenOn(): Boolean = try {
        (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
    } catch (e: Exception) {
        true
    }

    private fun registerScreenOnReceiver() {
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action != Intent.ACTION_SCREEN_ON) return
                    if (wakeActive && !appVisible) {
                        failStreak = 0
                        mainHandler.removeCallbacks(restartRunnable)
                        mainHandler.postDelayed(restartRunnable, 250)
                    }
                }
            }
            screenOnReceiver = receiver
            ContextCompat.registerReceiver(
                this, receiver, IntentFilter(Intent.ACTION_SCREEN_ON),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (e: Exception) {
            screenOnReceiver = null
        }
    }

    private fun unregisterScreenOnReceiver() {
        val r = screenOnReceiver ?: return
        screenOnReceiver = null
        try {
            unregisterReceiver(r)
        } catch (e: Exception) {
        }
    }

    private fun createChannels() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val service = NotificationChannel(CH_SERVICE, "Didi boi background service", NotificationManager.IMPORTANCE_LOW)
        service.description = "Keeps the assistant ready."
        nm.createNotificationChannel(service)
        val wake = NotificationChannel(CH_WAKE, "Wake phrase", NotificationManager.IMPORTANCE_HIGH)
        wake.description = "Shown when the wake phrase is heard."
        nm.createNotificationChannel(wake)
    }

    private fun buildNotification(): Notification {
        val name = Prefs.assistantName
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val listening = Prefs.wakeEnabled && micGranted() && wakeActive && !appVisible
        val text = if (listening) "Listening for \"${Prefs.wakePhrase}\". Tap to open." else "Tap to open."
        return NotificationCompat.Builder(this, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("$name is ready")
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startInForeground() {
        val notif = buildNotification()
        val specialUse = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val micType = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        val wanted = if (micGranted()) specialUse or micType else specialUse
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, notif, wanted)
            startError = null
        } catch (e: Exception) {
            try {
                ServiceCompat.startForeground(this, NOTIF_ID, notif, specialUse)
                startError = null
            } catch (e2: Exception) {
                try {
                    startForeground(NOTIF_ID, notif)
                    startError = null
                } catch (e3: Exception) {
                    startError = "Android blocked the background service. Open the app and try again."
                }
            }
        }
    }

    private fun sync() {
        val wantWake = Prefs.wakeEnabled && micGranted() && !appVisible
        if (!wantWake) {
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(resumeFallbackRunnable)
            if (wakeActive) stopWake()
        }
        if (wantWake && !wakeActive) startWake()
        updateNotification()
        updateBubble()
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification())
        } catch (e: Exception) {
        }
    }

    // ---------------- Wake phrase ----------------

    private fun startWake() {
        if (wakeActive || appVisible) return
        wakeActive = true
        failStreak = 0
        mainHandler.removeCallbacks(resumeFallbackRunnable)
        runOnMain {
            if (wakeActive && !appVisible) {
                ensureRecognizer()
                startRecognition()
            }
            updateNotification()
        }
    }

    private fun stopWake() {
        wakeActive = false
        listeningNow = false
        failStreak = 0
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.removeCallbacks(resumeFallbackRunnable)
        runOnMain {
            try {
                recognizer?.cancel()
            } catch (e: Exception) {
            }
            destroyRecognizer()
            updateNotification()
        }
    }

    private fun destroyRecognizer() {
        try {
            recognizer?.destroy()
        } catch (e: Exception) {
        }
        recognizer = null
    }

    private fun ensureRecognizer() {
        if (recognizer != null) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).also {
                it.setRecognitionListener(recognitionListener)
            }
        } catch (e: Exception) {
            recognizer = null
        }
    }

    private fun startRecognition() {
        if (!wakeActive || appVisible) return
        if (!micGranted()) {
            stopWake()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            failStreak++
            scheduleRestart(5000)
            return
        }
        ensureRecognizer()
        val r = recognizer ?: run {
            scheduleRestart(2000)
            return
        }
        if (listeningNow) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        try {
            listeningNow = true
            r.startListening(intent)
        } catch (e: Exception) {
            listeningNow = false
            scheduleRestart(1500)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!wakeActive || appVisible) return
        mainHandler.removeCallbacks(restartRunnable)
        var wait = delayMs
        if (failStreak > 0) {
            val shift = failStreak.coerceAtMost(6)
            val backoff = (500L shl shift).coerceAtMost(30000L)
            wait = max(wait, backoff)
        }
        // When the screen is off, back off instead of retrying fast.
        if (!isScreenOn()) wait = max(wait, 15000L)
        val since = SystemClock.elapsedRealtime() - lastTrigger
        if (since < 2800) wait = max(wait, 2800 - since)
        mainHandler.postDelayed(restartRunnable, wait)
    }

    private fun handleResults(bundle: Bundle?) {
        val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
        val phrase = Prefs.wakePhrase
        val sens = Prefs.wakeSensitivity
        for (t in list) {
            if (t != null && WakeMatcher.matches(t, phrase, sens)) {
                triggerWake()
                return
            }
        }
    }

    private fun triggerWake() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTrigger < 2800) return
        lastTrigger = now
        listeningNow = false
        mainHandler.removeCallbacks(restartRunnable)
        // Fully stop the wake listener before the chat screen takes the mic.
        wakeActive = false
        try {
            recognizer?.cancel()
        } catch (e: Exception) {
        }
        destroyRecognizer()
        // If the app cannot come to the front, resume listening later.
        mainHandler.removeCallbacks(resumeFallbackRunnable)
        mainHandler.postDelayed(resumeFallbackRunnable, 8000)
        updateNotification()

        val open = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("start_listening", true)
        }
        try {
            startActivity(open)
        } catch (e: Exception) {
        }
        try {
            val pi = PendingIntent.getActivity(
                this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(this, CH_WAKE)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("${Prefs.assistantName} is listening")
                .setContentText("Tap to talk to ${Prefs.assistantName}.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setAutoCancel(true)
                .setContentIntent(pi)
            val fullAllowed = if (Build.VERSION.SDK_INT >= 34) {
                try {
                    (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).canUseFullScreenIntent()
                } catch (e: Exception) {
                    false
                }
            } else {
                true
            }
            if (fullAllowed) builder.setFullScreenIntent(pi, true)
            NotificationManagerCompat.from(this).notify(WAKE_NOTIF_ID, builder.build())
        } catch (e: Exception) {
        }
    }

    // ---------------- Floating bubble ----------------

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun loadBubbleBitmap(sizePx: Int): Bitmap {
        val f = File(filesDir, "bubble.png")
        if (f.exists()) {
            try {
                val b = BitmapFactory.decodeFile(f.absolutePath)
                if (b != null) return b
            } catch (e: Exception) {
            }
        }
        return try {
            packageManager.getApplicationIcon(packageName).toBitmap(sizePx, sizePx)
        } catch (e: Exception) {
            Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        }
    }

    fun refreshBubble() {
        mainHandler.post {
            removeBubble()
            updateBubble()
        }
    }

    fun updateBubble() {
        mainHandler.post {
            val show = Prefs.wakeEnabled && !appVisible && Settings.canDrawOverlays(this)
            if (show) showBubble() else removeBubble()
        }
    }

    private fun showBubble() {
        if (bubbleView != null) return
        if (!Settings.canDrawOverlays(this)) return
        try {
            val size = dp(60)
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            val dm = resources.displayMetrics

            val container = FrameLayout(this)
            val img = ImageView(this)
            img.setImageBitmap(loadBubbleBitmap(size))
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            container.addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            container.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            container.clipToOutline = true
            container.elevation = dp(6).toFloat()

            val lp = WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = (dm.widthPixels - size - dp(12)).coerceAtLeast(0)
            lp.y = dp(96)

            val slop = dp(8).toFloat()
            var downX = 0f
            var downY = 0f
            var startX = 0
            var startY = 0
            var moved = false
            container.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX
                        downY = ev.rawY
                        startX = lp.x
                        startY = lp.y
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (abs(dx) > slop || abs(dy) > slop) moved = true
                        if (moved) {
                            lp.x = (startX + dx).toInt().coerceIn(0, (dm.widthPixels - size).coerceAtLeast(0))
                            lp.y = (startY + dy).toInt().coerceIn(0, (dm.heightPixels - size).coerceAtLeast(0))
                            try {
                                wm.updateViewLayout(container, lp)
                            } catch (e: Exception) {
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) openFromBubble()
                        true
                    }
                    else -> false
                }
            }

            wm.addView(container, lp)
            bubbleView = container
            bubbleParams = lp
        } catch (e: Exception) {
            bubbleView = null
            bubbleParams = null
        }
    }

    private fun removeBubble() {
        val v = bubbleView ?: return
        bubbleView = null
        bubbleParams = null
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            wm.removeView(v)
        } catch (e: Exception) {
        }
    }

    private fun openFromBubble() {
        try {
            NotificationManagerCompat.from(this).cancel(WAKE_NOTIF_ID)
        } catch (e: Exception) {
        }
        val i = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("start_listening", true)
        }
        try {
            startActivity(i)
        } catch (e: Exception) {
        }
        removeBubble()
    }
}
