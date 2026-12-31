# Skynet: a personal, on-device Jarvis for the Galaxy S25 Ultra

Wake word **"Convict"**. Understands **English, Hindi and Hinglish**. All AI runs **on-device**:
wake word, speech, the LLM and gestures. The internet is used for one thing only, downloading
models, and every request is shown in the in-app **Internet log** (see [Privacy](#privacy)).
Built for one user and sideloaded.

```
 Inputs                               Brain                              Hands
 ──────                               ─────                              ─────
 "Convict" + voice ─┐                                              ┌─► Call / WhatsApp reply & send
 WhatsApp/SMS notif ┤   FastParser (instant)                       ├─► UPI payment (you approve w/ PIN)
 Call state         ├─► └► on-device Gemma → JSON Rule ─► RuleEngine├─► Volume / media / Back / swipes
 Bank SMS / UPI     │      (confirm by voice)          (always on) ├─► Open apps, speak, notify
 Geofence / alarms  ┤                                              └─► Ledger + budget alerts
 Hand gestures ─────┘──────────────────────────────────────────────────► GestureActions (per app)
```

**The key idea:** the LLM only *writes* rules ("WHEN mom messages → reply …"). A deterministic engine
*runs* them, so automations are instant, reliable, and work without the model loaded.

## What it can do

| You say | What happens |
|---|---|
| "If mom messages today on WhatsApp, reply I'll call you at 8" | Rule: WhatsApp notification from Mom → reply through the notification's Reply action (works when the phone is locked), today only |
| "Papa ko call karna jab meri call khatam ho" | Rule: call ends → wait 2.5 s → call Papa |
| "I'm at my regular shop, pay 250" | Finds the nearest saved place → opens your UPI app with the payee and ₹250 filled in → **you** confirm with PIN/biometric |
| "Har roz subah 7 baje Rahul aur Priya ko good morning bhejo" | Daily 7:00 alarm → LLM personalises each message → WhatsApp opens → Send is tapped. If the phone is locked, you get a one-tap notification instead |
| "Alert me if I spend more than 3000 on food this week" | Every bank SMS / UPI notification is parsed into a local ledger. The rule fires once when the limit is crossed |
| "Kitna kharcha hua is mahine?" | Spoken summary with your top categories |
| "If Neha asks about dinner, politely say I'm busy" | Rule with an LLM-written reply in Neha's language (English/Hindi/Hinglish) |
| "Remember boss is Rajesh Sharma" | Saves a nickname. "mom/mummy/maa/मम्मी" and "papa/dad/पापा" are already treated as synonyms |
| "Gesture mode on" | Starts the front camera for hand gestures |
| "What are my rules?" / "Cancel the Neha rule" | Manage automations by voice |

Built-in, without any rule: alerts at **80% / 100% of your monthly budget**, an **unusual-day alert**
(today > 2× your 90-day average), and a **"Pay here?" notification** when you arrive at a saved shop
that has a UPI ID.

### Gestures (front camera, MediaPipe Hands)

| Gesture | Default action |
|---|---|
| ✋ Open palm, hold still ~0.4 s | **Arm** (short buzz). Stays armed 5 s after each gesture |
| 🤏 Claw (like gripping a knob) + twist | Volume up (clockwise) / down, 15° per step |
| ✋ Open palm, swipe **left** / **right** (as you see it) | **Back** / **Forward**. Forward = browser forward in Chrome, Samsung Internet, Firefox, Edge, Brave, Opera, DuckDuckGo; elsewhere smart "next" (track, reel, page) |
| ☝ After arming, draw a circle in the air with your index fingertip | **Clockwise = volume up, anticlockwise = volume down**, one step per ~300° (2 circles = 2 steps) with a haptic tick; reversing counts back |
| ✋ Open palm, swipe **up** / **down** | Scroll down / up (next / previous reel) |
| 🤏 Pinch (thumb taps index) | Media play / pause |
| ✌ V sign, hold | Screenshot |
| ☝ Point, hold | Not set |
| 👍 / 👎 Thumbs up / down, hold (no arming needed) | Confirm / cancel the latest pending action |
| ✊ Fist, hold ~1.2 s (no arming needed) | Exit gesture mode |

**Gesture map** (Home → "Gesture map", Setup, or Debug → Gestures → "Assign this gesture…"):
choose what each gesture does, globally or per app (an app's own choice beats Global). Targets are
built-ins (Back, Home, Recents, scroll, swipe, volume, media keys, screenshot, lock, notification
shade, confirm/cancel, disarm, exit) or **any command phrase** ("open YouTube", "torch on",
"call papa"), run through the normal command pipeline. Messages, calls and payments never run
silently: they post a "Shall I?" notification (👍 also confirms). Sensitivity (Strict / Normal /
Relaxed) is on the same screen. If directions feel reversed, use "Flip" in Setup.

## Setup

### 1. Install
- **Prebuilt APK:** copy `app-debug.apk` to the phone and tap it (allow "Install unknown apps").
- **Or build it:** open this folder in Android Studio, or run `./gradlew assembleDebug`. The hand
  model is fetched by `scripts/fetch_models.sh`, which must run before building.

### 2. Models (in the app, section **0 · Models**)
1. **⬇ Download wake-word model**: 36 MB, no login needed.
2. **Gemma** (the brain) is free but license-gated:
   - Tap **open license page** for the model you want and accept Google's license on Hugging Face.
   - Tap **Open Hugging Face token page**, create a **Read** token, paste it in the app, then **Save token**.
   - Tap **⬇ Gemma 3n E4B** (best Hindi/Hinglish, ~4.4 GB) or **E2B** (faster, ~3.1 GB). Use Wi-Fi.
3. Downloads run in the background with a progress notification. **Pause** keeps the partial
   file, and downloading again **resumes** where it stopped.
4. **Alternatives:** paste any `.task` link into **custom model**, or download the file in Chrome
   and use **📁 Import** (`.task` → LLM, Vosk `.zip` → wake word). Import needs no internet at all.

Developer route: `scripts/fetch_models.sh` + `scripts/push_models.sh` push models over adb.

### 3. Permissions (one-time)
Tap through section **1 · Setup** top to bottom:
- **Grant permissions**, then **background location** (choose "Allow all the time").
- **Accessibility → Skynet → On.** On a sideloaded app, Android first shows *"Restricted setting"*.
  Fix it in Settings → Apps → Skynet → ⋮ (top right) → **Allow restricted settings**, then try again.
  The same applies to Notification access.
- **Notification access**, **display over other apps**, **battery → Unrestricted**.
- **Download offline speech** (English India + Hindi).
- **Recommended, once from a computer:**
  `adb shell pm grant com.skynet.jarvis android.permission.WRITE_SECURE_SETTINGS`.
  This lets Skynet reconnect its own accessibility service when Android drops it (shown as ON but
  not connected), restore it after the kill switch, and switch location on/off with one tap.
- Samsung-specific: Settings → Battery → Background usage limits → make sure Skynet is **not** in
  "Sleeping apps" / "Deep sleeping apps".
- For spoken Hindi replies: Settings → General management → Text-to-speech → install the
  **Hindi** voice.

### 4. Teach it your world
- **Who is who:** save "mom → Mummy", "papa → Papa", "boss → …".
- **Places:** stand at your regular shop and save it with the **UPI ID from its QR code**
  (scan with any UPI app; the ID looks like `name@ybl`). Do the same for office and home.
- **Money:** set a monthly budget.

### 5. Use it
Tap **▶ Start Skynet**. This has to be a tap: Android blocks microphone services from starting at
boot, so after a reboot you'll get a "tap to start" notification. Then just say **"Convict"**,
wait for the beep, and speak.

## v0.9: navigate the phone, banking apps, your voice only

**Banking mode (Setup → Banking mode).** BHIM and many banking/UPI apps refuse to run while a
sideloaded accessibility service is on. Skynet doesn't hide from that check. It **genuinely turns its
accessibility off** before it opens a protected app (and the moment one comes to the front), then
turns it back on about 2 s after you leave. That needs the adb `WRITE_SECURE_SETTINGS` grant and
Usage access. Without them you get one "Turn back on" notification. Skynet never taps, types or reads
inside protected apps, and never types into password, OTP, PIN, UPI PIN or CVV fields in any app.
BHIM is on the list by default. PhonePe, GPay, Paytm and bank apps are offered as suggestions.

**Agent cursor.** Before every on-screen tap, type or scroll, a small pointer glides to the target
with a label ("Tapping *Network & internet*"), then acts. Touch the screen any time to take over:
the task pauses with "Your turn" · Resume / Stop. A screen task ends by itself after 5 minutes without
progress or when the screen turns off. Setup → Show agent cursor.

**Air cursor** (opt-in, Setup → Air cursor). In gesture mode, arm and hold ☝ still: your fingertip
moves a pointer (1€-filtered, 60 fps). Pinch = tap, pinch-hold = long-press, pinch and move = drag,
✌ up/down = scroll, ✊ = back to gestures. It never presses inside protected apps.

**Smarter screen tasks.** A short plan first, progress on the card, then act, check and reflect.
If a step changes nothing it re-plans, and it backs out of dead ends. It asks **"Keep going?"** after
8 screens (Setup: 4–20). Screens are trimmed to numbered elements, and the fixed instructions stay
prefilled, so each step sends the model 60–76% less text.

**Skills and "watch me".** A task the AI completed is saved as a skill and replayed next time
without the AI, every step still checked. If an app changed, the AI takes over from that step and the
skill is repaired. Say **"watch me"** / "dekho" / "देखो", do it yourself, say "done" / "ho gaya" and
name it. The text you typed becomes a slot ("search {q} on YouTube"). Password fields and message
bodies are never recorded. Memory → Skills lists, previews, renames and deletes them.

**Voice ID** (Setup → Voice ID). See below. Only your voice can approve calls, messages, payments and
unlocking.

**Fast and frugal.** Debug → Frames shows p50/p95 frame times against 16.6 ms. Battery card →
"Last 24 h" shows active time and wake-ups per feature. New features cost nothing while unused.
The release APK carries a Baseline Profile for faster startup.

Requirements FR-27…FR-44, research basis and tests: `docs/FR_PLAN_v09.md`.

## Reliable, checked actions (v0.8)

Every action, whether from voice, typing, a gesture, a routine, an automation or a suggestion, goes
through one coordinator (`exec/`), with the same checks:

- **Before each step** it checks that accessibility is on, whether the phone is locked, permissions and
  the app in front. If it can't go on, it hands over with a reason on the card ("Your turn": unlock,
  PIN/fingerprint screen, two equally good matches on screen, unreadable screen, missing permission).
- **After each step** it watches for the expected result (app in front, results on screen, text
  entered, screen changed, volume read back, e.g. "Volume is 5 of 15") before starting the next step.
  It retries at most twice, and only steps that are safe to repeat. Otherwise it stops and names the
  first step that failed.
- **No double actions:** each request has an id. An interrupted message, call or payment is never redone.
- **One policy for asking first:** sending, calling, paying, buying and deleting always show a review
  and confirmation, from every source. Automations are no longer silent.
- **Stop:** "stop", "ruko", "bas" or "रुको", the card or notification Cancel, or 👎 cancels running and
  queued work and releases the mic, audio focus and model.
- **Corrections:** "no, I meant Spotify", "not mom, papa", "nahi yaar 7", "नहीं, पापा".
- **Text on screen is data, not instructions:** screen, message and web text reaches the on-device model
  wrapped as untrusted data. Instruction-like text is neutralised, and steps that only it asked for
  are refused.
- **Receipts:** Home → Recent receipts shows what was asked, each step's expected and observed result,
  and the outcome. They stay on the phone for 30 days (at most 200), and message or typed text is
  never stored.
- **Memory:** Home or Setup → Memory lists aliases, places, routines, rules, receipts, access history
  and habits. You can edit or delete each one.
- **Rules tab:** each routine and automation has Pause/Resume, **Preview** (a dry run that shows each
  step, whether it would ask first or need an unlock, and any blocker, without running anything) and
  Delete.
- **Status pill:** LISTENING, WORKING, YOUR TURN, REVIEW, DONE, STOPPED, ERROR, and the AI model status.
- **Heat, memory and battery:** features pause or slow down when the phone is hot, low on memory or
  low on battery, and the Battery card says why.
- **Private by default:** the execution trace (Debug → Log, EXEC) and log export hide phone numbers,
  UPI ids, amounts, message text and contact names unless you choose otherwise.

Requirements traceability (FR-01…FR-26) and the test for each one are listed in `docs/FR_PLAN.md`.

## Talking to it like Jarvis

- **Chains:** "open YouTube and search lofi then set volume to 5", "torch on aur volume badhao",
  "volume kam karo uske baad screenshot lo". Each step runs in order; a step that fails stops the chain.
- **Conversation mode:** after it answers, it keeps listening for about 7 seconds (a soft pip tells
  you), so the next command needs no "Convict". Say "that's all" / "bas" / "thank you" to end it.
  "it", "there" and "that app" refer to what you just did. Toggle it in Setup → Preferences.

## Live task card and "Your turn"

While Skynet works in other apps, a small card at the bottom shows each step (✓ as it lands).
Before anything you can't undo — send, call, pay, book — it stops at **Your turn**: tap Send /
Cancel, or just say yes/no. A quiet "Skynet · Working on…" notification mirrors it with Cancel.
Turn the card off in Setup → Preferences.

## Lock screen

Say "Convict" while the phone is locked and a panel opens over the lock screen. Quick things
(volume, media, torch, time, reminders, spending) run without unlocking; calls, messages,
payments, opening apps and screen control ask you to unlock first.

## Routines

"When I say movie night, open YouTube, set volume to 8 and turn on do not disturb" — or
"jab main bolu movie night to …", "जब मैं बोलूँ … तो …" — or Rules → **New routine**. Then just
say "movie night". Sensitive steps are still read back first.

## For you (proactive suggestions)

Learned on the phone from what you do: habits ("you usually open this around 9 on weekdays"),
routines you say on a schedule, home/leaving/headphones/charging, and — only if you turn it on —
your calendar (DND before meetings). Cards on Home; at most 3 quiet notifications a day, never in
quiet hours (23:00–07:00); "Never suggest this" sticks. Message text, payments and taps are never
recorded. Setup → Proactive suggestions.

## Your own gestures

Gesture map → **Record new gesture**. Three kinds:

- **Sequence** (default): a short movement of your whole hand, recorded like a clip:
  open palm → fist → open palm, a wave, turning your hand over, counting 1-2-3, pinch-and-pull.
  Recording starts when your hand moves and stops after ~0.6 s of stillness (max 5 s). Each take
  replays as a looping stick figure so you can check it, and you can redo a single take.
  Choose "After arming" or "Any time". Built-in gestures that look like the start of your
  sequence wait briefly so they don't fire halfway through it.
- **Hand pose**: a still pose (e.g. 🤘).
- **Motion**: a shape you draw with your index fingertip after arming (Z, ✓, star…).

You record each one three times; Skynet sets the match threshold from how consistent your takes
are and warns if it's a plain pose, a plain swipe, or too close to another gesture. Then pick what
it does, everywhere or per app. Debug → Gestures shows the best match, distance vs threshold and
margin, so you can tune it. Sequences are matched only for the hand you recorded with.

## Voice

Setup → **Voice**: pick the speech engine and the best installed on-device voice for English and
Hindi, with preview, speed and pitch. Voices that need the internet are never used. For a much
more human voice, download the optional **neural voice** (Piper via sherpa-onnx, runs on the
phone; ~39 MB engine + ~21 MB per voice, consent-gated and checksum-verified). Replies are short
and varied; Setup → Preferences → "Speak confirmations" controls how chatty quick actions are.
Licences: the downloaded engine includes espeak-ng (GPL-3.0); the Hindi Piper voices are
CC BY-NC-SA 4.0 (personal use). Neither is bundled in the APK.

### Voice ID (FR-41)

Setup → **Voice ID**: say "Convict, open YouTube" 3–5 times (a level meter shows you're heard; takes
that are too quiet, too loud/clipped, too short or unlike the others are rejected). Skynet averages
the speaker embeddings into your voiceprint and sets the match threshold from how steady your takes
were. After each wake word, the audio of "Convict" is checked against it on the phone:
- **Sensitive only** (default): calls, messages, payments, buying/deleting, pressing Send/Pay, contact
  changes, and anything that would need an unlock. Everyday commands are never slowed down.
- **Everything**: every spoken command (the check runs alongside speech recognition).
- **Off**.

Not your voice → "I don't recognise your voice", refused and written to the access log as suspicious.
Not sure → it asks on the screen (card / 👍), never by voice. Typed commands are unaffected. The
voiceprint is an AES-GCM-encrypted file in app-private storage with its key in the Android Keystore;
no audio is ever saved, and Delete removes both. Test shows your score against the threshold.
Model: 3D-Speaker **CAM++** (VoxCeleb, 16 kHz, ~28 MB) run by the same downloaded sherpa-onnx engine;
it loads only after a wake word and unloads after 2 idle minutes. Licence: 3D-Speaker models are
Apache-2.0 (trained on VoxCeleb, CC BY 4.0); not bundled in the APK. The download is SHA-256-pinned and
refused until the hash is pinned in `ModelCatalog.VOICE_ID_SHA256`.

## Look and feel (v0.10 "Ember")

The app carries the design of the Convict section on the author's portfolio: a warm near-black ground
lit by a copper glow, serif headings (Source Serif 4), Inter for text, copper kickers and one peach accent.
Home opens on the **orb**: ~2,400 particles that morph between a sphere (listening), a torus knot
(thinking), an open hand (gestures) and a phone (on-device), following what Skynet is doing. Drag to
spin it, tap it to talk, or pick a shape from the pills. Below it, a terminal shows what Skynet last heard
and what it did. The orb is drawn with plain Canvas (no GL), allocates nothing per frame, spins at half
rate when idle, and **stops completely** after 20 s without a touch, when Home isn't visible, in battery
saver, or when animations are off.
Fonts: Inter, Source Serif 4 and Caveat, bundled under the SIL Open Font License 1.1
(`app/src/main/assets/licenses/fonts_OFL.txt`).

## Battery

Skynet doesn't run everything at once (Setup → **Battery**):
- **Wake word — Smart:** listens while the screen is on; with the screen off only when charging,
  in the car or with headphones. Silence never reaches the recognizer.
- **AI model** is freed from memory after 2/10/30 min with the screen off, and reloads when you say "Convict".
- **Gesture camera** pauses face down and while the screen is off, slows down when no hand is
  visible, and ends itself after 10 min without a hand.
- **Location assistant:** tap **"I'm home now — remember this Wi-Fi"** once. When you leave
  (home Wi-Fi lost plus walking, or the car connects) with location off, Skynet asks whether to turn it on; when you're
  back home, it switches it off again. It only ever turns off location it turned on itself.
- **Last 24 h** (Setup → Battery, and Debug → Battery): a per-feature ledger (wake word, voice command,
  voice ID, gesture camera, AI model loaded, AI inference, neural voice, audio focus, banking poller,
  agent session, Watch me, location, sensors, suggestion & routine alarms) of minutes held and wakeups,
  in hourly buckets kept on the phone. Features you don't use show zero. Screen loops (status pill, Home
  refresh, Debug panels) only run while the app is on screen.

## How it stays fast

Each command takes the fastest route that can handle it:

1. **Instant grammar**, in milliseconds: open, search in an app, play, tap, type, scroll, media, torch, lock, call, message, volume and more, in English, Hinglish and Hindi. App names are matched against installed apps at run time, including names spoken in Hindi, so nothing is hardcoded per app.
2. **What the app supports**: Skynet asks Android what each app can do (search, play-by-name, share, links) and hands the request straight to the app.
3. **Screen control**: through accessibility it taps, types, scrolls and uses an app's search box in any app.
4. **On-device Gemma**: runs on the GPU, stays loaded while listening, uses a compact prompt with a reused fixed part, and stops generating as soon as the answer is complete. It handles conditional or unusual requests and multi-step tasks on screen.

Debug → Log → **PERF** shows how long each stage took.

Smoothness (FR-42): **Debug → Frames** measures frame times (p50 / p95 / worst / jank %) per screen and for
the task card, for up to 5 minutes, then stops on its own. Idle screens draw nothing. A release build
(`./gradlew assembleRelease`, same signing key as debug) ships a Baseline Profile, so startup and the
main screens are precompiled on install.

## Kill switch

Use the power icon in the header or the **Skynet** Quick Settings tile. Turning it off stops every service, alarm, geofence and the AI model, disables everything that can wake the app (boot, SMS, notifications, accessibility) and exits. It uses no battery until you turn it back on, and your data is kept. Turning it back on restores
whatever was running, including the accessibility service (automatically with the adb grant
above, otherwise Skynet shows you where to switch it back on).

## Logs

Setup → **Export all logs to a file** (or Debug → Log → Export) saves the debug log, the
categorized access log and the internet log into one text file you choose. Nothing is uploaded.

## Debug mode

The **Debug** tab lets you test each part on its own. Dry run is on by default, so nothing is actually performed:

- **Gestures**: live front-camera preview with the 21-point hand skeleton drawn on top. It shows the detected pose, finger extension ratios against their thresholds, wrist roll, knob angle, swipe distance, armed timer and the current app, plus what each gesture *would* do in that app.
- **Command**: type or speak a command. Shows which path handled it (instant parser or Gemma), the compiled rule JSON, the raw LLM output and the timing. You can then run it for real.
- **Voice**: wake word state, a simulated "Convict", and TTS tests in English and Hindi.
- **Senses**: accessibility and foreground app status, test Back and swipe, and fake WhatsApp, call-ended and place-entered events so you can watch your rules fire.
- **SMS parser**: paste a bank SMS and see the amount, merchant and category it reads.
- **Log**: a live, filterable feed of EVENT / RULE / ACTION / GESTURE / VOICE / BRAIN / NET.
- **Frames**: frame-time measurement per screen (see *How it stays fast*).
- **Battery**: the last-24-hour per-feature ledger.

## Model choices (all free, all on-device)

| Job | Model | Size | Notes |
|---|---|---|---|
| Wake word | Vosk small en-IN, 2-word grammar | 36 MB | Keyword-spots "convict" |
| Commands → text | Android on-device recognizer (en-IN / hi-IN) | system | Android 14+ also auto-switches between the two languages |
| Brain | Gemma 3n E4B / E2B int4 via MediaPipe LLM Inference | 2–4 GB | Loaded on demand, unloaded after 3 idle minutes |
| Hands | MediaPipe Hand Landmarker | 8 MB | ~5 fps idle scan, full rate once a hand is visible |
| Voice out | Android TTS (en-IN / hi-IN) | system | |
| Voice ID | 3D-Speaker CAM++ via sherpa-onnx speaker embeddings | ~28 MB | Optional; runs only after a wake word |

**Without the LLM installed,** the instant fast path still works: call X, X ko call karo, volume,
pay N here, spending questions, remember, budget, gesture mode, list rules. Anything conditional
("if / when / jab / every day") needs the LLM.

## Privacy

- **Access log** (Setup): every access to contacts, camera, microphone, location, SMS, phone, notifications or accessibility, and every internet request or message sent, grouped by category. Android itself reports each access (AppOps auditing). Suspicious events (camera or microphone used when nothing should be using them, access by unrecognised code, untracked network traffic) and blocked ones notify you immediately.
- **Consent**: nothing goes online without an Allow dialog that shows exactly what will be sent. Cloud speech recognition is off by default. Backups and device-to-device transfer are disabled.
- Anything that acts in your name (sending messages, calls, payments, pressing Send/Pay/Buy) asks you first.
- **Processing:** voice, messages, contacts, transactions and camera frames are processed and
  stored only on the phone.
- **Internet use is limited to downloading models**, enforced at three levels:
  1. **One gateway.** `net/Net.kt` is the only code that opens connections.
     `NetworkIsolationTest` fails the build if network code appears anywhere else.
  2. **Allowlist.** HTTPS only, to `huggingface.co`, `hf.co`, `alphacephei.com` and
     `storage.googleapis.com`. Every redirect hop is checked, and anything else is blocked and logged.
  3. **Internet log** (section 8). Every request is listed with time, host, path, status, bytes and
     duration. Signed query strings are stripped, and your Hugging Face token is never logged.
     Your token is sent only to `huggingface.co`, never to CDNs.
- **Cross-check:** the log shows Android's own per-app traffic counter next to what Skynet logged.
  Android's number is slightly higher (TLS and header overhead), but a big gap would mean
  unlogged traffic.
- **Caveat:** third-party libraries (MediaPipe, Vosk) are linked in. They don't use the network for
  local models, but compiled library code can't be inspected the same way. The traffic
  cross-check is how you'd catch it if one did.

## Honest limits
- **WhatsApp proactive send** (good-morning messages) needs the phone **unlocked**: it drives the
  real UI. Otherwise you get a one-tap/👍 notification. *Replies* to incoming messages work while
  locked. Keep volumes personal: WhatsApp may flag bulk automation.
- **Payments always stop at your UPI PIN/biometric.** Some UPI apps cap or block intent payments to
  personal (non-merchant) UPI IDs. Shop QR UPI IDs work best.
- **Wake word:** Vosk keyword spotting gives some false triggers in noisy rooms. For best accuracy,
  train a dedicated "Convict" model with [openWakeWord](https://github.com/dscripka/openWakeWord)
  and swap it in behind `WakeWordDetector`'s `start()`/`stop()` API.
- **Bank SMS formats vary.** `finance/TransactionParser.kt` covers common Indian formats and has
  unit tests. Add your bank's format as a test case if something is missed.
- **Gesture thresholds** (`GestureConfig`) are tuned on synthetic data. Expect to adjust
  `openRatio` / `curledRatio` / `swipeMinDx` for your hand and lighting.
- **Not yet built:** long-press side key to launch (requires `VoiceInteractionService`), an
  accessibility-driven "do anything in any app" screen agent, scanning QR codes to save a shop's
  UPI ID automatically.

## Project map
```
app/src/main/java/com/skynet/jarvis/
  core/      JarvisApp, Graph (wiring), EventBus, Memory (aliases), Lang (en/hi), Notifications
  voice/     JarvisService (always-on), WakeWordDetector ("Convict"), SpeechInput, Speaker, VoiceSession
  brain/     FastParser (instant), LlmBrain (Gemma), Prompts, RuleCompiler, CommandRouter
  rules/     Rule model (JSON schema the LLM emits), RuleEngine, RuleStore, Scheduler, Describe
  actions/   ActionExecutor, WhatsApp, Upi, JarvisAccessibilityService
  events/    NotificationListener (+ReplyCache), CallMonitor, Places (geofences), receivers
  finance/   TransactionParser, Ledger, BudgetWatcher, Finance
  gestures/  GestureEngine (pure, tested), HandTracker (CameraX+MediaPipe), GestureActions, GestureService
  models/    ModelManager (download/import/install), ModelDownloadService (background + progress)
  net/       Net (the only network gateway), NetPolicy (allowlist), NetLog (internet log + traffic audit)
  ui/        MainActivity (shell + tabs), screens/ (Home, Rules, Money, Setup, Debug),
             neo/ (NeoPOP-style toolkit: pop buttons, cards, meter, ranked bars), debug/ (landmark overlay)
```

## Tests
`./gradlew test`. Covers the transaction parser, the English/Hinglish fast parser, the gesture
state machine (knob, swipe, arm, fist, thumbs-up), the network allowlist and redaction, and the
network-isolation guard.

---
© 2026 Akash Kumar Yadav. All rights reserved. See [LICENSE](LICENSE).
