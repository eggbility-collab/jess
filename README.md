# Jess — Android phone-control assistant

Jess is a native Android app (Kotlin, one module) that controls the phone by typed or voice command.

## What it does (v1)

- Open apps by name.
- Type text into the focused field.
- Tap things by label and send messages.
- Find settings on screen (scrolls and searches).
- Long-press items.
- Delete an app with two "are you sure" prompts.
- Voice input with the phone speech recognizer, spoken replies with Android text-to-speech.
- Brain: OpenRouter. The key is pasted in the app Settings and stored on the device only (EncryptedSharedPreferences). It is never hardcoded or logged.
- Two modes in Settings: "Watch it work" (step label on screen) and "Background" (no step overlay).
- Wake phrase (default "yo"): a foreground service listens with the speech recognizer. When it hears the phrase it opens the app and starts listening. Toggle, phrase and sensitivity are in Settings.
- Assistant name is changeable in Settings (default "Jess").
- Floating bubble: while wake phrase is on, a round bubble with a chosen picture stays at the top right when the app is in the background. Tap it to open Jess and start listening. Change the picture from the gallery in Settings.

## Setup on the phone (Honor X9c / MagicOS)

1. Install the APK from the GitHub Release (allow install from unknown sources).
2. Open the app, tap Settings.
3. Allow Microphone, Notifications, Display over other apps, Accessibility (Installed apps > Jess > On) and Battery unrestricted.
4. In Honor settings: Settings > Battery > App launch > Jess > turn off automatic management and allow Auto-launch, Secondary launch, Run in background.
5. Paste the free OpenRouter key from openrouter.ai/keys and tap Save settings.
6. Optional: turn on the wake phrase toggle and tap Save settings.

## Build

GitHub Actions builds a debug APK on every push to `main` and publishes it to the release tagged `apk-latest`.

Local build: `gradle assembleDebug` with Java 17 and Android SDK 35.
