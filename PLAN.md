# Kavach — build plan for an unattended Claude Code session

> **You are building this alone overnight. The owner is asleep.**
> - Do not stop to ask questions. When something is unclear, pick the most reasonable option,
>   write it in `DECISIONS.md` (one line: decision + why), and keep going.
> - Work milestone by milestone (below). After each milestone: run the tests, commit with a
>   clear message, push, and update `STATUS.md`.
> - Never put real API keys, passwords or service-account files in the repo.
> - You cannot make real phone calls. Everything that needs a real phone goes in the
>   "Morning checklist" in `STATUS.md`, with exact steps for the owner.

---

## 1. The product in one paragraph

**Kavach** is an Android phone app that protects parents with low digital literacy from scam
calls, set up once by their son or daughter. The child installs the APK on the parent's
Android phone and makes Kavach the **default phone app**. After that the parent does nothing.
When a call comes from a number that isn't in the parent's contacts and the parent answers,
the app **automatically merges a second line (the "Kavach line", a Twilio number) into the
call**. The Kavach server receives the call audio, transcribes it live with **Sarvam**
(Hindi / English / Hinglish), and an **AI judge (Gemini on Vertex AI)** plus fast red-flag
rules decide if it is a scam. The child gets a **real-time WhatsApp alert** with the exact
words that gave it away. On a confirmed scam the app **cuts the call** and tells the parent
in simple Hindi, on screen and out loud, why it did.

Built first for India (digital-arrest, OTP, KYC, AnyDesk scams), for a hackathon (SLAY HACKS,
deadline 25 Dec 2026, 5 PM EST) and later the Twilio Voice AI hackathon.

Important platform facts (do not fight them):
- Android does not let normal apps hear call audio, even the default phone app. That is why
  the app merges the Kavach line: the audio reaches the server over the phone network.
- The default phone app *can* answer, place, hold, merge (conference) and disconnect calls
  through `InCallService` / `android.telecom.Call`.
- Google Play Protect in India blocks sideloaded apps that request SMS-reading, notification
  listener or accessibility permissions. **Never request** `READ_SMS`, `RECEIVE_SMS`,
  `BIND_NOTIFICATION_LISTENER_SERVICE` or `BIND_ACCESSIBILITY_SERVICE`.
- Auto-merge may not work on every phone/carrier. The app must fail safe (see §4.4).

---

## 2. What already exists

`server/` is a working Node.js prototype (tests pass, `npm test`):
- Twilio voice webhook `/voice` → bidirectional media stream `/media` (8 kHz µ-law).
- Live STT via Deepgram (`src/stt/deepgram.js`), red-flag rules for Indian scams
  (`src/analyzer/rules.js`, English + Devanagari Hindi + Hinglish), AI judge via Anthropic
  (`src/analyzer/llm.js`), call session with risk that never drops (`src/analyzer/session.js`),
  beeps into the call, WhatsApp/SMS alerts via Twilio (`src/alerts.js`), live dashboard
  (`public/`), demo mode with sample calls (`samples/`).

Read `server/README.md` and the code before changing anything. Keep all existing tests passing.

---

## 3. Target repo layout

```
/PLAN.md            this file
/DECISIONS.md       every judgement call you made
/STATUS.md          what works, what is untested, morning checklist
/server/            Node.js backend (existing, extended)
/android/           new Android app (Kotlin, Jetpack Compose)
/docs/DEMO.md       2–3 minute demo video script
/docs/DEVPOST.md    draft Devpost submission text
/.github/workflows/android.yml   builds the debug APK on every push, uploads it as an artifact
```

---

## 4. Android app (`/android`)

### 4.1 Tech
- Kotlin, Jetpack Compose, minSdk 29 (Android 10), targetSdk = latest stable, Gradle Kotlin DSL,
  single `app` module. No Firebase, no Google Play services dependency.
- Package name `app.kavach.guard`. App name "Kavach". Default language Hindi with English
  fallback (`values/strings.xml` English, `values-hi/strings.xml` Hindi). Big text, big buttons,
  high contrast. The parent should never need to read anything small.

### 4.2 Becoming the default phone app
- `InCallService` (`KavachInCallService`) declared with `android.permission.BIND_INCALL_SERVICE`,
  meta-data `android.telecom.IN_CALL_SERVICE_UI = true`, intent filter `android.telecom.InCallService`.
- An activity that handles `ACTION_DIAL` / `ACTION_VIEW` with `tel:` (required for the dialer role).
- Request the role with `RoleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER)`.
- Because Kavach replaces the phone app, it must do the basics well:
  - Incoming call screen (full-screen intent notification + activity): caller name/number,
    huge green Answer and red Reject buttons.
  - In-call screen: caller, timer, Mute, Speaker, End. A small "Kavach is protecting this call"
    badge with a shield when protection is active.
  - Simple dialer (big keypad) and contacts list (read-only, from `ContactsContract`).
  - Recent calls can be skipped if time is short (note it in DECISIONS.md).
- Use a foreground service of type `phoneCall` while a call is active.

Permissions: `CALL_PHONE`, `READ_PHONE_STATE`, `READ_CONTACTS`, `READ_CALL_LOG` (optional),
`POST_NOTIFICATIONS`, `USE_FULL_SCREEN_INTENT`, `FOREGROUND_SERVICE`,
`FOREGROUND_SERVICE_PHONE_CALL`, `INTERNET`, `PACKAGE_USAGE_STATS` (special access, granted in
Settings during setup). Use `<queries>` for the specific banking/UPI/remote-access packages you
check; do not use `QUERY_ALL_PACKAGES`.

### 4.3 Setup flow (done once by the child, on the parent's phone)
1. Welcome (Hindi + English): what Kavach does, in 3 short lines.
2. Child enters: child name, child WhatsApp number, parent name, parent phone number (+91…),
   alert language (Hindi default). Server URL is pre-filled from `BuildConfig.SERVER_URL`
   but editable (hidden under "Advanced").
3. **Parent consent screen**: plain Hindi text, also spoken with Android `TextToSpeech` (hi-IN):
   "आपके बेटे/बेटी {childName} आपकी फ़ोन कॉल्स को धोखे से बचाना चाहते हैं। अनजान नंबर की कॉल पर
   Kavach सुनेगा। आवाज़ सेव नहीं होगी। क्या आप सहमत हैं?" Big button "हाँ, मैं सहमत हूँ".
   Store consent time. No consent → no protection.
4. Make Kavach the default phone app (role request).
5. Grant permissions, then usage access (open `Settings.ACTION_USAGE_ACCESS_SETTINGS` with a
   clear "turn on Kavach" instruction).
6. Register with the server: `POST /api/families` → returns `familyId`, `deviceToken`,
   `kavachLineNumber`. Save in EncryptedSharedPreferences (or DataStore if simpler; note it).
7. "Test protection" button: calls the Kavach line on its own so the child sees the server
   receive it (dashboard shows "Test call from {parent}").
8. Done screen: "Mummy is protected." The child can open a settings screen later behind a
   long-press + 4-digit PIN the child sets (so the parent can't change things by accident).

### 4.4 Auto-merge (the core trick) — implement carefully, log everything
On `onCallAdded(call)` in the `InCallService`:
1. Ignore outgoing calls the parent makes, emergency numbers, and numbers in contacts
   (normalise to E.164 before comparing). Only **incoming calls from unknown numbers**
   are protected.
2. When that call becomes `STATE_ACTIVE` (parent answered):
   - `POST /api/calls/start` with `{otherNumber, startedAt}` (auth: deviceToken).
   - Place the Kavach line call: `telecomManager.placeCall(Uri.fromParts("tel", kavachLineNumber, null), extras)`.
     Telecom normally holds the first call automatically; if not, call `scamCall.hold()` first.
3. When the Kavach call becomes `STATE_ACTIVE`, merge. Try in order, stopping at the first that works
   (check `call.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)` and `getConferenceableCalls()`):
   a) `kavachCall.conference(scamCall)`
   b) `scamCall.conference(kavachCall)`
   c) if a conference call already exists, `conferenceCall.mergeConference()`
4. Success = a conference call appears containing both children, within 8 seconds.
5. **Fail safe**: if not merged within 8 s, or anything throws:
   disconnect the Kavach call, `unhold()` the parent's call, and continue in
   **signals-only mode** (§4.5). The parent must never be left on hold or cut off by a failed merge.
6. Every step (state changes, capabilities, which method was tried, result, timings) goes to
   an in-app **Debug log** screen and is sent to `POST /api/debug/log` so the owner can read it
   from the dashboard in the morning.
7. A hidden **"Merge test" screen** (in the child settings): enter any number, call it, and run
   the same auto-merge with the Kavach line, showing each step live. This is the owner's
   first test on a real phone.

Carrier conference-call tones or a short hold beep are acceptable.

### 4.5 On-device signals (work even if the merge fails)
While a protected call is active, sample every 5 s and send changes to `POST /api/calls/signal`:
- `call_duration_min` (unknown caller, minutes so far)
- `banking_app_foreground` — foreground app (via `UsageStatsManager` events) is a banking/UPI
  app: Google Pay, PhonePe, Paytm, BHIM, SBI YONO, HDFC, ICICI iMobile, Axis, Kotak, PNB,
  Bank of Baroda (put the package list in one Kotlin file, easy to extend)
- `remote_app_foreground` / `remote_app_installed_during_call` — AnyDesk, TeamViewer,
  TeamViewer QuickSupport, RustDesk, AirDroid
- `screen_unlocked_many_times` is optional, skip if short on time.

### 4.6 Live link to the server during a protected call
- Open a WebSocket `wss://SERVER/app?token=deviceToken` when a protected call starts; close it
  when the call ends. Reconnect with backoff. No push service needed.
- Messages from server:
  - `{"type":"risk","level":"caution"|"scam","risk":n,"reasonHi":"…","reasonEn":"…"}`
    → show a large banner on the in-call screen (amber for caution, red for scam) with the reason.
  - `{"type":"cut","reasonHi":"…","reasonEn":"…"}` → disconnect the scam call (and the Kavach
    line), then open a full-screen red **"Call cut for your safety"** screen in Hindi and speak it
    with TextToSpeech, e.g. "यह कॉल धोखा थी, इसलिए काट दी गई। किसी को OTP या पैसे मत दीजिए।
    {childName} को आपके बारे में बता दिया गया है।" Buttons: "{childName} को कॉल करें" (big) and "ठीक है".

### 4.7 Build
- `./gradlew assembleDebug` must succeed. Output `android/app/build/outputs/apk/debug/app-debug.apk`.
- `BuildConfig.SERVER_URL` from `android/local.properties` key `kavach.serverUrl`, default
  `https://CHANGE-ME.example.com`.
- GitHub Actions workflow `.github/workflows/android.yml`: on push, set up JDK 21 and the
  Android SDK, run `./gradlew assembleDebug testDebugUnitTest`, upload the APK as an artifact
  named `kavach-debug-apk`. This is how the owner downloads the APK.
- Unit tests (JVM) for: phone-number normalisation + "is unknown" logic, the merge state machine
  (mock `Call` objects through an interface/wrapper so it is testable), message parsing.
- If the Android SDK can't be installed in this cloud session, still write all code, make
  the GitHub Actions workflow correct, and say so in STATUS.md.

---

## 5. Server changes (`/server`)

### 5.1 Speech-to-text: Sarvam (keep Deepgram as fallback)
- New `src/stt/sarvam.js` with the same interface as `DeepgramStream` (`send(mulawBuffer)`,
  events `final`, `interim`, `error`, `close`). Pick provider with `STT_PROVIDER=sarvam|deepgram`
  (default `sarvam`).
- Read Sarvam's streaming docs first: https://docs.sarvam.ai (WebSocket endpoint
  `wss://api.sarvam.ai/speech-to-text/ws`, header `Api-Subscription-Key`). Use the official
  Node SDK if it fits, otherwise raw `ws`.
  - Use the current streaming model (Saaras v3 or whatever the docs recommend), **mode `codemix`**
    (Hindi in Devanagari, English words in English), `language-code` `hi-IN` (configurable),
    **sample rate 8000** — the docs say 8 kHz must be set both as a connection parameter and in
    the audio config.
  - Twilio sends µ-law 8 kHz. Convert to 16-bit PCM little-endian with `mulawToLinear` in
    `src/audio/mulaw.js` (wrap as WAV if the API requires it), buffer ~200–500 ms per send.
  - Handle the flush/end-of-speech signals the API offers so finals arrive quickly.
- Env: `SARVAM_API_KEY`, `SARVAM_MODEL`, `SARVAM_LANGUAGE=hi-IN`, `SARVAM_MODE=codemix`.
- Unit-test the audio conversion and the message parsing with recorded/fixture JSON.

### 5.2 AI judge: Gemini on Vertex AI (keep Anthropic as fallback)
- `LLM_PROVIDER=vertex|anthropic` (default `vertex`). Same `judgeTranscript()` contract and the
  same JSON schema and system prompt as `src/analyzer/llm.js`.
- Vertex auth, support both:
  - `VERTEX_API_KEY` (Vertex AI express mode) if set, or
  - service account via `GOOGLE_APPLICATION_CREDENTIALS` (use `google-auth-library`),
  with `VERTEX_PROJECT`, `VERTEX_LOCATION` (default `asia-south1` if the model is available
  there, else `us-central1` — check the Vertex docs), `VERTEX_MODEL` (default: the current
  fast Gemini Flash model per docs; keep it configurable).
- Ask for JSON output (`responseMimeType: application/json`). Keep the existing
  `extractJson`/`clampResult` safety.
- Add the Hindi reason fields the app needs: `parent_message_hi` already exists — reuse it.

### 5.3 Families, devices and pairing
- Storage: a small JSON file store (`data/families.json`, path from `DATA_DIR`), loaded at start,
  written atomically. No database needed for the prototype.
- `POST /api/families` (from the app's setup) → `{familyId, deviceToken, kavachLineNumber}`.
  Stores child name + WhatsApp, parent name + phone, language, consent time.
  `kavachLineNumber` from env `KAVACH_LINE_NUMBER`.
- `POST /api/calls/start`, `POST /api/calls/signal`, `POST /api/calls/end` (auth: `Authorization: Bearer deviceToken`).
- **Pairing a Twilio call to a family** in `/voice`: first by `From` == the family's parent
  phone (normalise both). If no match, pair with the most recent `/api/calls/start` from any
  device within the last 30 s that has no Twilio leg yet. Unpaired calls still get analysed
  and shown on the dashboard as "Unpaired call".
- Test calls from the setup screen show as "Test call from {parent}" and never alert.

### 5.4 Decisions, alerts and auto-cut
- Fold device signals into the session risk:
  `remote_app_foreground` → treat as a critical red flag (floor 80);
  `banking_app_foreground` during an unknown call → +20; call longer than 20 min → +15;
  longer than 45 min → +25 (digital-arrest calls run for hours).
  Show signals on the dashboard as red flags with plain reasons.
- Caution (≥ 40): send `risk` to the app (banner), soft beep in the call, **WhatsApp the child**
  ("Heads-up: {parent} is on a call with an unknown number that shows warning signs…").
- Scam (≥ 70): send `risk` scam, 3 beeps, WhatsApp the child and the parent (existing messages).
- **Auto-cut only when near-certain**: level is scam AND (a critical rule hit — OTP, PIN/CVV/card,
  remote app — OR AI risk ≥ 85 OR `remote_app_foreground`). Then send `cut` to the app and
  WhatsApp the child: "Kavach cut {parent}'s call: {reason}. Call them now." Log every cut with
  the evidence. Below that: warn, never cut.
- Never auto-cut a call from a saved contact (the app doesn't protect those anyway).
- Signals-only mode (merge failed): same rules with just signals; no audio evidence.

### 5.5 Child dashboard
- Keep the existing dashboard. Add a family view at `/f/{familyId}?k={viewKey}` (viewKey
  returned at registration and sent to the child in a WhatsApp welcome message) that shows only
  that family's calls, signals, red flags, cuts, and the device debug log.
- WhatsApp welcome to the child after registration: "Kavach is now protecting {parent}. You'll get
  alerts here. Dashboard: {link}". (Child must have joined the Twilio WhatsApp sandbox.)

### 5.6 Deploy-ready
- `server/render.yaml` (Render web service, Node 20, `npm start`, health check `/api/status`),
  and notes for running locally with ngrok. Update `.env.example` with every new variable.
- Twilio: document setting the voice webhook `https://SERVER/voice` (POST).

### 5.7 Tests
- Keep all 19 existing tests green. Add tests for: Sarvam audio conversion, Vertex response
  parsing, family registration + pairing (by From, by recent start, unpaired), signal scoring,
  the auto-cut rule (cuts only when near-certain; never on caution), the `/app` WebSocket
  sending `risk` and `cut`, and a full simulated flow: app registers → calls/start → fake
  Twilio stream with injected transcript lines → scam → `cut` message received by a fake app
  socket → child alert recorded (dry-run).
- Add a `npm run simulate:full` script that runs that flow and prints it, for the demo.

---

## 6. Docs

- `docs/DEMO.md`: a 2–3 minute video script. Open on the moment that matters: a fake
  "Mumbai Police / digital arrest" call to "Mummy's" phone → the app merges silently → the
  child's WhatsApp buzzes with the exact words → the AI hears "OTP bataiye" → the call is cut and
  Mummy's phone says why in Hindi. Then: how setup works (child, once), the consent screen,
  responsible AI, and "built for India, works for any family".
- `docs/DEVPOST.md`: project name, tagline ("An AI phone app that protects parents from scam
  calls — set up once by their children"), inspiration, what it does, how we built it (Android
  default dialer + auto-merge, Twilio Media Streams, Sarvam codemix STT, Gemini on Vertex,
  red-flag rules), AI & responsible use (consent, no audio stored, explains every flag, only
  cuts when near-certain, fails safe), challenges (Android blocks call audio → merge trick;
  carrier merge differences), what's next (telecom partnership, more Indian languages, iPhone
  not possible yet). Differentiation vs Truecaller/Google: they mostly judge *who* is calling or
  only run on some phones; Kavach understands *what is being said* in Hindi/Hinglish, alerts the
  family live, and works on any Android. Mark every claim that still needs a real-phone test.

---

## 7. Milestones (commit + push after each)

1. Repo scaffolding: DECISIONS.md, STATUS.md, workflow file, Android project skeleton that builds.
2. Server: Sarvam STT + Vertex judge behind provider switches, with tests.
3. Server: families, pairing, signals, auto-cut rule, `/app` WebSocket, family dashboard, tests,
   `simulate:full`.
4. Android: default dialer basics (incoming, in-call, dialer, contacts) + setup flow + consent.
5. Android: auto-merge state machine + fail-safe + debug log + Merge test screen + unit tests.
6. Android: signals, server link, banners, cut screen with Hindi TTS.
7. Docs (DEMO.md, DEVPOST.md), README update, STATUS.md with the morning checklist.

If time runs short, finish in this order of importance: 1, 2, 3, 5, 4, 6, 7 — the merge test
screen and a working server matter most.

---

## 8. STATUS.md must end with this morning checklist (fill in real values)

1. Download the APK from the latest GitHub Actions run (artifact `kavach-debug-apk`).
2. Deploy the server (Render) or run it locally + ngrok; set env vars from `.env.example`.
3. Point the Twilio number's voice webhook to `https://SERVER/voice`.
4. Install the APK on the test Android phone, run setup, make Kavach the default phone app.
5. Open **Merge test**, call a second phone, watch each step. Send the debug log screenshot if it fails.
6. Real flow: from the second phone, call the test phone, answer, read a scam script from
   `server/samples/`, watch the dashboard, WhatsApp and the auto-cut.
7. List of anything untested or stubbed, with file paths.
