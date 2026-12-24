# Didi boi — Phase 0 Audit Report

Date: 2026-12-24
Repository: https://github.com/eggbility-collab/jess (public, branch `main`, HEAD `2fc63de55510503b1f51b01b77d5c7fb4816cf4a`)
Package: `com.eggbility.jess` (verified in `app/build.gradle.kts` and `AndroidManifest.xml`)
Target device: HONOR X9c, Android 15 / MagicOS 9
Scope: Phase 0 audit, baseline build, prioritized plan. No Phase 1 code changes in this turn (this report only).

---

## 1. Build and repository baseline

### Repository structure
- Single Gradle module: `:app` (Kotlin, Android application).
- 10 Kotlin source files in `app/src/main/java/com/eggbility/jess/`:
  `MainActivity.kt`, `SettingsActivity.kt`, `JessService.kt`, `JessAccessibilityService.kt`,
  `Agent.kt`, `OpenRouter.kt`, `Prefs.kt`, `WakeMatcher.kt`, `AppLauncher.kt`, `JessApp.kt`.
- Resources: 2 layouts (`activity_main`, `activity_settings`), `strings.xml`, `styles.xml`, `themes.xml`,
  `colors.xml`, 3 shape drawables + 1 vector notification icon, adaptive launcher icons, 1 accessibility config.
- Manifest: `AndroidManifest.xml` (see section 4).
- Build: AGP 8.7.3, Kotlin 2.0.21, Gradle 8.9 (CI-provided, **no wrapper in repo**), Java 17,
  compileSdk 35, targetSdk 35, minSdk 26, versionCode 1, versionName 1.0.
- Dependencies: core-ktx 1.13.1, appcompat 1.7.0, material 1.12.0, activity-ktx 1.9.3,
  security-crypto 1.1.0-alpha06, coroutines-android 1.8.1. HTTP uses `HttpURLConnection` (no OkHttp).
- CI: `.github/workflows/android-apk.yml` builds `assembleDebug` on push to `main`, uploads artifact,
  publishes `jess-debug.apk` to release tag `apk-latest` with `overwrite_files: true`.
- Tests: **none**. No `src/test`, no `src/androidTest`, no CI test step, no lint step.
- Secrets: **none in the repository or history** (checked all files and 11 commits). API key is entered in the app only.

### Git history (11 commits, 2026-12-24 01:06–02:11 UTC)
8feba89 initial → edbc8f7 gradle/manifest/workflow → e5eb989 main layout → 4d1aef2 resources →
0220055 settings layout → 76dbe1b app/prefs/launcher/wake → aa11360 OpenRouter+Agent →
ddfa997 accessibility+settings logic → cdef4af settings logic → 7189cdf main chat logic →
2fc63de foreground service + bubble (HEAD).

### GitHub Actions history (10 runs)
Last run `51489207687` on `2fc63de`: **success**. Earlier runs failed on code errors that were fixed.
Release `apk-latest` contains `jess-debug.apk` (6,629,905 bytes), updated 2026-12-24T02:12:59Z.
Public download URL: https://github.com/eggbility-collab/jess/releases/download/apk-latest/jess-debug.apk

### Local build baseline (re-run for this audit)
Toolchain: Temurin JDK 17, Gradle 8.9, Android SDK Platform 35, Build-Tools 34.0.0 and 35.0.0.
Command: `gradle assembleDebug --no-daemon`.
Result: **BUILD SUCCESSFUL in 4m 10s**, 33 tasks executed, 0 errors.
APK: `app/build/outputs/apk/debug/app-debug.apk`, 6,629,977 bytes,
sha256 `f2be6355a86b410e94b57384d98029401b1e3c505693a9714b4dec7b11d351b0`.
Same byte size as the pre-rename local build; CI APK is 72 bytes smaller (different build metadata).
Build is reproducible. **No tests exist to run, so no test baseline exists.**

### Live provider check (OpenRouter `/api/v1/models`, 2026-12-24)
- 490 models listed, 18 with zero prompt and completion price.
- Current default in `Prefs.kt`: `meta-llama/llama-3.3-70b-instruct:free` → **MISSING from OpenRouter today.**
- Preferred model per owner: `z-ai/glm-5.3:free` → **EXISTS**, price 0/0, context 1,048,576.
- Other free models available now include: `openrouter/free`, `google/gemma-4-31b-it:free`,
  `google/gemma-4-26b-a4b-it:free`, `nvidia/nemotron-3.5-super-vl:free`,
  `nvidia/nemotron-3.5-lightning:free`, `nvidia/nemotron-3-ultra-550b-a55b:free`,
  `nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free`, `liquid/lfm-3-1.7b:free`,
  `recursive/flint-v1.1:free`, `~z-ai/glm-latest:free`, `prime-intellect/intellect-4:free`,
  `scaledown/toolcall:free`, `particle-ai/particle-1:free`, `~recursive/flint-latest:free`
  (plus two non-chat audio models `google/lyria-4`, `google/lyria-3-*` which must be filtered out of the picker).
  The free list changes often; it must not be hardcoded as the only option.

---

## 2. Architecture as found

- **Singletons:** `Prefs`, `Agent`, `OpenRouter`, `AppLauncher`, `WakeMatcher` are Kotlin `object`s.
  `JessService` and `JessAccessibilityService` expose static `instance` references.
- **UI:** one chat screen (`MainActivity`) and one long settings screen (`SettingsActivity`). Chat is a
  `LinearLayout` of `TextView` bubbles, kept in memory only. Theme is light (`#F7F7FA`) with blue accent.
- **Brain loop (`Agent.run`):** blocking-style JSON-per-step loop, max 8 steps, stops after 2 consecutive
  failed steps. One OpenRouter chat call per step with the visible screen text as the next "Observation".
  System prompt asks for `{"say","action","arg"}` with 12 actions: none, open_app, type_text, click_text,
  long_press, find_setting, scroll_down, scroll_up, back, home, recents, wait.
- **Delete flow:** local regex `Agent.parseDelete` intercepts "delete/remove/uninstall … app …", then two
  `AlertDialog`s in `MainActivity`, then `Agent.deleteApp` opens the app-info settings page and lets
  accessibility tap Uninstall/Remove and OK. Not routed through the LLM.
- **Phone control (`JessAccessibilityService`):** on-demand screen tree dump (up to 50 lines),
  text/desc/hint matching, click/long-click via `performAction`, fallback to coordinate gesture,
  `ACTION_SET_TEXT` typing, scroll, back/home/recents, accessibility-overlay step HUD in watch mode.
- **Voice (`MainActivity`):** system `SpeechRecognizer` (single turn), replies with `TextToSpeech`.
- **Wake + bubble (`JessService`):** one foreground service (`microphone|specialUse`) that restarts the
  system `SpeechRecognizer` in a loop when wake is on, matches with `WakeMatcher`, opens `MainActivity`
  with `start_listening=true` and posts a high-priority full-screen-intent notification as fallback.
  Floating bubble is a `TYPE_APPLICATION_OVERLAY` circular image view, draggable, shown only while
  wake is on and the app is in the background; tap opens app and starts listening.
- **Storage (`Prefs`):** all settings and the API key in `EncryptedSharedPreferences`
  (`jess_secure_prefs`, MasterKey AES256-GCM). Fallback path on failure: plaintext
  `jess_prefs_fallback` (see findings).

---

## 3. Findings (ordered by severity)

### A. Critical bugs / security

**A1. The default AI model no longer exists (fresh installs fail on the first command).**
`Prefs.DEFAULT_MODEL` is `meta-llama/llama-3.3-70b-instruct:free`. OpenRouter `/models` today does not
contain that model. A new user, or any user who never edited the model field, sends the command, gets
HTTP 404, and sees "The model is not available. Tap 'Load free models'…". Not a crash, but the app is
unusable until the user manually changes the model. Also the hint text in `activity_settings.xml` still
shows the dead model ID.

**A2. Plaintext fallback for the API key.** `Prefs.init` catches any error from `EncryptedSharedPreferences`
and silently opens a plain `SharedPreferences` file (`jess_prefs_fallback`), then stores the OpenRouter
key there unencrypted. This directly violates directive §20 ("never fall back to plain unencrypted
prefs"). There is also no user-visible warning, and no migration path back.

**A3. Two speech recognizers run at once after the wake phrase.**
`JessService.triggerWake()` opens `MainActivity` with `start_listening=true` and restarts its own
wake loop after 300 ms. `MainActivity.onResume` then starts its own `SpeechRecognizer` session. On
Android only one recognition session is reliable at a time; the service loop and the chat mic will
fight (`ERROR_RECOGNIZER_BUSY`/`ERROR_CLIENT`), produce spurious error bubbles, or the command mic will
not start. The service also keeps looping while the app is in the foreground.

**A4. Setting text replaces the whole field instead of appending.** `typeText()` uses
`ACTION_SET_TEXT` on the focused (or first) editable field. If the field already contains text (a
pre-filled message box, a search box with an old query), the existing text is erased. The agent prompt
says "type in the field", so this is a data-loss surprise in the target app.

**A5. Action results are reported without verification.**
- `tapAt()` returns `true` when the gesture is merely dispatched (no callback), so `clickNode` /
  `longPressNode` can report success when nothing was tapped.
- `findNode` does not check that the node is visible on screen; off-screen nodes can be selected and
  get off-screen coordinates.
- `deleteApp` returns "I opened the app info … and tapped Uninstall" without checking whether the
  uninstall confirmation appeared or the app is gone. It ignores the result of the `OK` click.
- The delete flow opens the system app-info page and clicks fixed labels `Uninstall`/`UNINSTALL`/`Remove`;
  on MagicOS the wording/placement of the confirm step is unverified (no device test possible here).

**A6. No way to stop a running task; state is lost on rotation or process death.**
- `Agent.run` runs in `lifecycleScope`; destroying `MainActivity` cancels it mid-step with no message.
  Rotation recreates the activity and wipes all chat bubbles.
- `busy` is a plain `Boolean`; `submitInput()` silently drops typed text while busy, and `startListening`
  replies "I am still working" but there is no Stop/Cancel control, no pause, no task log.

**A7. Silent error swallowing everywhere.** More than 25 empty `catch (e: Exception) { }` blocks
(TTS, recognizer, service start, bubble, overlay, HUD, notification). Failures such as foreground
service start rejection or overlay add failure produce no message and no diagnostics. The rules say
"do not silently ignore errors".

### B. Android 15 / MagicOS behavior and limits

**B1. Notification permission is never requested in the normal flow.** `POST_NOTIFICATIONS` (Android 13+)
is only requested by a button in Settings. The permanent notification, the wake fallback notification,
and the full-screen-intent notification can be suppressed until then. The foreground service can still
start, but its notification is hidden and the wake fallback never shows.

**B2. Full-screen intent is not checked.** On Android 14/15 a non-calling app's full-screen intent does
not launch unless the user grants it; the code does not call `NotificationManager.canUseFullScreenIntent()`
nor offer Settings. The direct `startActivity()` from the background service can also be blocked; the
app relies on the overlay permission to allow it, which is not guaranteed by Android rules.

**B3. Wake-word loop limits (documented, not fixable in-app).** Continuous restart of the system
`SpeechRecognizer` stops when the screen is off or the app is restricted; it also uses microphone
continuously (persistent notification required by Android, correctly shown) and can be battery-heavy.
The service never checks `PowerManager.isInteractive()` and keeps restarting every 350 ms when
recognition is unavailable, which can waste battery. Recognition depends on the Google speech service
and usually needs a network connection.

**B4. No restart after reboot, no process-recreation handling, no battery/thermal awareness.**
There is no `BOOT_COMPLETED` receiver and no `START_STICKY` re-entry logic for wake (only default
`START_STICKY`). No thermal or battery checks (Phase 9).

**B5. No release build/signing.** Only a debug APK is produced (debug-signed, `debuggable=true`, ~6.6 MB).
That is fine for sideloading, but the API key sits on a debuggable app. A stable release pipeline needs
a signing key stored as a GitHub secret, or a documented decision to keep debug signing.

### C. Agent / OpenRouter robustness

**C1. No model fallback.** Only `Prefs.model` is used. A 429/404/empty reply just tells the user to
change settings by hand. The directive asks for free-first with automatic backups.
`OpenRouter.freeModels()` is only used by the Settings picker; it does not exclude non-chat free models
(`google/lyria-*`), and the picker dialog may contain entries that cannot do chat.

**C2. Reply parsing is brittle.** `extractJson` takes the first `{` to the last `}`; if the model adds
text with braces or returns truncated JSON (e.g. `max_tokens=900` reached mid-object), the object fails
to parse and the raw text is **spoken aloud** with `onSay(plain)`. Reasoning-heavy free models
(GLM 5.x can think) can hit 900 tokens before the JSON, wasting a step.

**C3. No repeat-action guard, no step-limit message, no offline distinction.** The model can repeat
the same action up to 8 times; when the loop ends at 8 steps with no `say`, the reply is only
"I could not finish that. Try a simpler command." Network errors show "I could not reach OpenRouter: …"
instead of an offline message, and there is no connectivity check anywhere.

**C4. No provider abstraction, no usage tracking, no per-task models, no context management.**
OpenRouter is called directly from `Agent`. Conversation history is never sent (each command starts
fresh); that avoids context bloat but means no follow-up questions or memory.

**C5. `friendlyError` matches provider text.** It checks substrings like `401`, `429`, `insufficient`,
`not a valid model`; real OpenRouter messages vary. Regex-safe, but unreliable.

**C6. Hardcoded device naming.** The OpenRouter `X-Title` header and prompts still say "Jess".
`Agent.systemPrompt` tells the model never to delete apps and to ask the user to type "delete app X",
which is consistent with the local regex.

### D. Accessibility service

**D1. `parseDelete` edge cases.** "delete app" (no name) returns the app name `"app"`; "delete Facebook"
(without the word "app") is not intercepted and goes to the LLM, which tells the user to retype it.
The regex also catches "remove app …" inside longer sentences only at the start (`^…$`), which is good.

**D2. `findNode` fuzzy scoring can pick the wrong node.** Score 4 matches any label containing the first
5 characters of the query; the first node in tree order wins, not the closest/best visible one. No
preference for clickable nodes. No deadline/staleness check between dump and action.

**D3. Screen dump limits.** `describeScreen` caps at 50 lines (collect stops at 121 nodes), depth 30,
no password-field masking note, no window title/package label, no indication of scroll position,
selected tab, toggles beyond checkbox flags. `flagRetrieveInteractiveWindows` is declared but only
`rootInActiveWindow` is used, so dialogs in other windows are missed on some devices.

**D4. `typeText` picks the first editable field when none is focused** (can type into the wrong field),
and does not verify the field content changed.

**D5. HUD and bubble.** Watch-mode HUD uses `TYPE_ACCESSIBILITY_OVERLAY` and is non-touchable — good.
Bubble position is not saved between restarts; the bubble only exists while wake is on; no
compact/expanded modes, no listening animation, no status.

### E. Architecture limits relative to the directive (not bugs; roadmap work)

- **Identity:** app label, strings, README, launcher name all still say "Jess"; no "Didi boi" anywhere.
  Package `com.eggbility.jess` must stay to preserve installed data.
- **UI:** light theme with blue accent, not the dark palette `#080D18` / `#121B2B` / yellow `#FFD43B`;
  no chat history, no sidebar, no status states beyond "Listening…"/"Working…"/"Step: …", no waveform,
  no quick actions. No light/dark switch.
- **First launch:** no guided setup; all settings on one long scroll page; no "how should Didi address you"
  title, no separate spoken/written address, no voice speed/pitch/voice selection, no privacy prefs,
  no appearance settings, no model-per-task, no backup/restore, no offline models.
- **No memory** (user facts, tasks, conversations, task history), **no notification listener**
  (NotificationListenerService not declared), **no reminders/scheduling** (no AlarmManager/WorkManager),
  **no screen understanding** (no MediaProjection/screenshot path, no vision model selection),
  **no call-style interface**, **no proactive triggers**, **no offline command handling** (everything needs
  the cloud LLM; only app open/delete/greetings work without network), **no local AI**, **no multi-provider**.
- **No usage/task logs**, no undo, no result verification layer, no plan display for multi-step tasks.
- **No tests**, no lint gate, no Gradle wrapper.
- **Code organization:** `MainActivity` mixes chat UI, voice, delete dialogs and agent callbacks;
  `SettingsActivity` is a single 350-line file; `Agent` mixes prompt building, JSON parsing, execution and
  delete flow. Phase 1 should not rewrite these, but new code should go into separate files
  (see plan) to prepare Phases 2–8.

### F. What is good and must be preserved

- Simple, reliable single-module build; no third-party bloat; no secrets in the repo; key never logged;
  `allowBackup=false`, cleartext traffic disabled, network security OK.
- Key is encrypted on the normal path (`EncryptedSharedPreferences` + Android Keystore MasterKey).
- Clear separation between deterministic delete flow (double confirm) and LLM actions.
- Watch/background mode, editable assistant name, wake phrase toggle/phrase/sensitivity, floating bubble
  with gallery picture, wake matching logic (`WakeMatcher` has sensible exact/fuzzy rules; "yo" exact only).
- Accessibility actions with `performAction` first and gesture fallback; well-behaved on-demand screen
  reads (no event-driven spying); no hidden recording.

---

## 4. Permissions and exported components (as found)

| Item | Status | Notes |
|---|---|---|
| INTERNET | normal | OpenRouter HTTPS only |
| RECORD_AUDIO | runtime | requested on mic button; not part of guided setup yet |
| SYSTEM_ALERT_WINDOW | special | bubble + HUD-related overlay; Settings button |
| FOREGROUND_SERVICE (+ MICROPHONE, SPECIAL_USE) | normal | wake service; property subtype declared |
| POST_NOTIFICATIONS | runtime | only via Settings button; not requested in main flow (B1) |
| REQUEST_IGNORE_BATTERY_OPTIMIZATIONS | normal | direct request dialog from Settings |
| USE_FULL_SCREEN_INTENT | normal/special | not checked with `canUseFullScreenIntent()` (B2) |
| VIBRATE | normal | declared, unused |
| `MainActivity` | exported=true | only launcher intent; `start_listening` extra is not sensitive |
| `SettingsActivity` | exported=false | good |
| `JessAccessibilityService` | exported=true + `BIND_ACCESSIBILITY_SERVICE` | correct pattern |
| `JessService` | exported=false | good |
| `<queries>` | launcher + RecognitionService | good; no QUERY_ALL_PACKAGES |
| allowBackup | false | good |

No new permissions are needed for Phase 1.

---

## 5. Prioritized plan

### Phase 1 — Stability, security, correctness (next, small steps, test after each)
Order chosen so the app is usable and safe first; no rewrites, no new features from other phases.

1. **Rename to "Didi boi" (identity only).** App label, strings, README, prompt names, OpenRouter
   `X-Title`, notification channel text. Keep package/applicationId `com.eggbility.jess`, keep prefs
   file name and keys (data preserved). Update setup text. No new permissions.
2. **Fix the model default and add free fallback chain.**
   - Default `z-ai/glm-5.3:free`; if the saved model equals the dead old default, migrate it.
   - Verify `z-ai/glm-5.3:free` is still free/available at startup of a command; on failure
     (404 / no endpoints / 429 / empty reply / timeout) try the next free chat model from a short
     verified list (`openrouter/free`, `google/gemma-4-31b-it:free`, `google/gemma-4-26b-a4b-it:free`,
     `nvidia/nemotron-3.5-lightning:free`, …) using the live `/models` check where possible.
   - Filter out non-chat models (e.g. audio) in `freeModels()`; warn in Settings if the typed model ID
     does not end in `:free` or is not in the live free list.
   - Add a request timeout/retry policy that does not repeat failed actions.
3. **Remove the plaintext key fallback (security).** If encrypted storage fails, do not write the key
   in plaintext: keep settings/key in memory for the session, tell the user clearly, offer a retry.
   Add migration: if `jess_prefs_fallback` exists from an earlier run, move values into encrypted
   storage and delete the plaintext file. Never log the key.
4. **Fix microphone/session conflicts.**
   - Service wake loop must pause while `MainActivity` is visible and resume on background.
   - After wake trigger, service must wait until the activity owns the mic (no 300 ms self-restart
     race); handle `ERROR_RECOGNIZER_BUSY` with one clean retry, no error spam in chat.
   - Request `POST_NOTIFICATIONS` as part of enabling wake/permission flow; check
     `canUseFullScreenIntent()` and show a Settings shortcut when denied.
   - Battery guard: when screen is off or recognition fails repeatedly, back off (grow delay, stop
     after N failures, resume on screen-on) instead of restarting every 350 ms.
5. **Make chat and command state robust.**
   - Keep chat/state across rotation and short process death (saved instance state or small local store).
   - Add Stop/Cancel while a command runs; cancel the coroutine and stop further steps; show "Stopped".
   - Do not drop typed input while busy; show clear states: Idle, Listening, Processing, Executing,
     Speaking, Error (full state machine and animations stay for Phase 2/8).
   - TTS: stop/flush on new command and on pause; dispose correctly; handle missing TTS data.
   - Fix recognizer cancel-before-start duplicate error paths; map errors once.
6. **Harden the agent loop and replies.**
   - Stricter JSON extraction (first balanced object only, strip code fences, never speak raw markup;
     if invalid, one repair attempt with a short format reminder, then a clear error).
   - Raise/stop-token awareness so JSON is not cut at `max_tokens`; handle `finish_reason == length`.
   - Repeat-action detection (stop after the same action+arg twice), visible step budget message,
     offline vs server error distinction with connectivity check, no silent failure.
   - Delete flow: verify the uninstall confirmation/result; if the app is still installed, say so and
     ask the user to finish manually; fix `parseDelete` edge cases ("delete app" alone, "delete X"
     without "app" should route to the LLM explanation or ask).
7. **Accessibility reliability fixes (minimal, before Phase 3 engine).**
   - Visible-node filtering (screen bounds), best-candidate scoring (prefer clickable, exact, nearest
     to top/center), stale-node handling, gesture completion callback instead of fire-and-forget.
   - Generated and readable text typing: append when a field already has text (or replace only when
     empty), verify content after setting.
   - Screen dump: include window/package label, scroll hints, flags; do not read password fields.
8. **Error handling and diagnostics.** Replace empty catches with logged (non-sensitive) diagnostics and
   user messages where it matters; ensure no key/private text is ever logged.
9. **Build quality.** Add Gradle wrapper (pinned 8.9) so local and CI builds match; add JUnit unit tests
   for `WakeMatcher`, `parseDelete`, JSON extraction, model-fallback selection, prefs migration logic;
   run `gradle test` in CI before assembling the APK. Decide on release signing (keep debug signing for
   sideload unless a key is provided; document it).
10. **CI + release.** Rebuild debug APK through Actions, publish to `apk-latest`, keep repo public,
    verify the asset downloads without login.

### Later phases (summary; not in Phase 1)
- **Phase 2 — UI redesign:** dark palette `#080D18`/`#121B2B`/`#202C3D` with yellow `#FFD43B` accent,
  chat bubbles/status/quick actions, conversation history, settings categories (11 sections from §18),
  "How should Didi address you?" title (spoken/written), floating bubble states/animation, listening
  indicator, responsive layouts, light/dark option.
- **Phase 3 — Execution engine:** plan display, verification after each action, multi-step task
  progress/logs/cancel/pause/resume, retries only on safe idempotent steps, app/website flows, volume
  and settings shortcuts, explain errors, screen-change observation.
- **Phase 4 — Notification intelligence:** NotificationListenerService, watchlist (people/apps/keywords/
  quiet hours), local history with review/delete/retention, read-aloud, queries about missed items.
- **Phase 5 — Reminders/automations:** AlarmManager/WorkManager schedules, triggers, routines,
  status active/paused/failed/completed, exact-minute honesty.
- **Phase 6 — Screen understanding:** MediaProjection on demand, explicit observation sessions with
  visible indicator, vision model choice, screenshot upload confirmation.
- **Phase 7 — Memory & intelligence:** local memory store (explicit facts, tasks, history), searchable
  dashboard, provider/model abstraction with free-first fallback, usage display only from provider data,
  local AI for simple intents/offline commands.
- **Phase 8 — Voice & proactive:** wake word tuning, voice customization (speed/pitch/voice/languages
  incl. Filipino), spoken notifications, call-style interface, interruption handling, triggers.
- **Phase 9 — Optimization & release:** battery/thermal/memory, permission dashboard, offline mode,
  backup/restore (encrypted), update check, regression tests, release signing.
- **Future:** Windows companion — not now.

---

## 6. Reporting format (section 26)

### Completed
- Full repository inspection: all 10 Kotlin files, 2 layouts, all resources, manifest, Gradle files,
  workflow, README, `.gitignore`, git history (11 commits), Actions history (10 runs), release assets.
- Live OpenRouter model check (490 models, 18 free; default model confirmed missing; GLM 5.3 free confirmed).
- Baseline build reproduced locally: BUILD SUCCESSFUL, debug APK 6,629,977 bytes, sha256 recorded.
- This audit report and prioritized plan.

### Fixed
- Nothing. Phase 0 is audit only; no source code was changed.

### Tested
- Local debug build from clean toolchain (JDK 17, Gradle 8.9, SDK 35): success.
- GitHub Actions baseline: last run on `2fc63de` success; release asset present.
- OpenRouter `/api/v1/models` reachability and free-model list (2026-12-24).
- Repository/history scan for secrets: none found.

### Unverified
- Everything on a real HONOR X9c / MagicOS 9: installation, accessibility tree of MagicOS apps,
  Uninstall wording in Honor app info, wake word with screen on/off, bubble overlay, battery
  optimization behavior, notification/full-screen-intent behavior, speech recognizer availability.
- No unit or instrumentation tests exist, so no behavior is test-covered.
- Real OpenRouter chat completion with a live key (no key is available here by design).

### Remaining
- All findings A1–A7, B1–B5, C1–C6, D1–D5 and every feature area for Phases 2–9 listed above.

### Next
Phase 1, in this order: (1) rename to Didi boi, (2) default model `z-ai/glm-5.3:free` + automatic free
fallback + picker filtering, (3) remove plaintext key fallback, (4) fix wake/mic double-session and
notification permission checks, (5) robust chat state + Stop button + TTS lifecycle, (6) agent JSON/error
hardening + delete verification, (7) accessibility visible-node/gesture-result/text-append fixes,
(8) diagnostics, (9) Gradle wrapper + unit tests + CI test step, (10) APK via Actions and release check.

---

## 7. Files changed / dependencies / permissions / decisions / limits / risks

- **Files changed:** added `docs/phase-0-audit.md` only. No Kotlin, XML, Gradle or workflow changes.
- **Dependencies added/removed:** none.
- **Permissions changed:** none.
- **Architecture decisions (for Phase 1, not yet implemented):**
  - Keep package `com.eggbility.jess` and existing prefs file/keys so installed user data survives.
  - Keep single module, no new heavy libraries; add only JUnit for unit tests.
  - Introduce a small model-fallback helper (separate file) used by `Agent`; keep free-first policy.
  - Keep local deterministic delete flow with double confirmation.
- **Known limits to document in the app/README:** wake loop depends on system speech service and
  stops when screen is off or the system restricts the app; background activity launch and full-screen
  intent are controlled by Android 15; accessibility cannot see secure screens or system permission
  dialogs; typing depends on each app's accessibility tree; free model list changes without notice.
- **Build results:** local `gradle assembleDebug` success (4m 10s, APK 6,629,977 bytes); CI baseline
  success on `2fc63de`.
- **Risks:** default model outage (A1) makes the current release fail on first use; plaintext key
  fallback (A2) can leak the key on Keystore failure; duplicate mic sessions (A3) and unverified
  actions (A5) cause confusing behavior on the device; every change in Phases 1–9 must be verified on
  the real phone by the owner before it is called working.
