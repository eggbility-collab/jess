# Didi boi — Android phone assistant

Didi boi is a native Android app (Kotlin, one module) that controls the phone by typed or voice command.
The app package stays `com.eggbility.jess` so existing installs keep their settings. The repository and APK file
are also named `jess`; the APK file is `jess-debug.apk`.

## What it does

- Open apps by name.
- Type text into a field (adds to existing text; sets text when the field is empty).
- Tap things by label and help send messages.
- Find settings on screen (scrolls and searches).
- Long-press items.
- Delete an app with two "are you sure" prompts, then check that the app is really gone.
- Voice input with the phone speech recognizer, spoken replies with Android text-to-speech.
- Brain: OpenRouter, free models only. Default model: `z-ai/glm-5.3:free`. If a free model is
  unavailable, busy or returns an empty/blocked reply, the app tries the other free chat models
  automatically: `nvidia/nemotron-3.5-lightning:free`, `google/gemma-4-31b-it:free`,
  `particle-ai/particle-1:free`.
- The key is pasted in the app Settings and stored on the device only (EncryptedSharedPreferences).
  It is never hardcoded or logged. If encrypted storage fails, the key stays in memory only and the
  app shows a clear message; plaintext is never written.
- Two modes in Settings: "Watch it work" (step label on screen) and "Background" (no step overlay).
- Wake phrase (default "yo"): a foreground service listens with the speech recognizer. The wake
  listener stops completely while the chat screen is open and resumes when the app goes to the
  background. The wake phrase can stop when the screen is off; the service backs off then and
  retries when the screen turns on.
- Assistant name is changeable in Settings (default "Didi boi").
- Floating bubble: while wake phrase is on, a round bubble with a chosen picture stays at the top
  right when the app is in the background. Tap it to open Didi boi and start listening. Change the
  picture from the gallery in Settings.
- Chat bubbles survive screen rotation. A Stop button cancels the current request or task.
- Status line shows: Idle, Listening, Processing, Executing, Speaking, Error, Offline.

## Setup on the phone (Honor X9c / MagicOS)

1. Install the APK from the GitHub Release (allow install from unknown sources).
2. Open the app. Allow notifications when asked (needed for the wake alert).
3. Tap Settings.
4. Allow Microphone, Notifications, Display over other apps, Accessibility (Installed apps > Didi boi > On),
   Battery unrestricted, and Full-screen wake alert.
5. In Honor settings: Settings > Battery > App launch > Didi boi > turn off automatic management and allow
   Auto-launch, Secondary launch, Run in background.
6. Paste the free OpenRouter key from openrouter.ai/keys and tap Save settings.
7. Optional: turn on the wake phrase toggle and tap Save settings.

## Build and tests

GitHub Actions runs unit tests (`./gradlew testDebugUnitTest`) and builds a debug APK
(`./gradlew assembleDebug`) on every push to `main`, then publishes the APK to the release tagged
`apk-latest`.

Local build: `./gradlew testDebugUnitTest assembleDebug` with Java 17 and Android SDK 35.
Tests cover model fallback rules, reply JSON parsing, delete-command parsing, wake-phrase matching and
preference migration logic.
