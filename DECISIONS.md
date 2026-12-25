# Decisions

One line each: decision — why. Doc URLs used are listed at the end.

## Process
- Commits are local only (no GitHub remote in this session) — owner's instruction; push in the morning.
- Hard stop at 04:45 IST, no new features after 04:30 IST — owner's instruction. Unfinished items are listed in STATUS.md.

## Server
- Sarvam STT uses the **Realtime** endpoint `wss://api.sarvam.ai/speech-to-text-realtime/ws` with `saaras:v4`, not `/speech-to-text/ws` as PLAN.md says — the current docs call `/speech-to-text/ws` legacy and say new code should use `saaras:v4`; `saaras:v3` is legacy.
- Sarvam: audio is sent as 16-bit PCM (`encoding=linear16`, `sample_rate=8000` on the connection) converted from Twilio µ-law with `mulawToLinear` — the plan asks for PCM, and the Realtime API takes 8 kHz only as a connection parameter. Sarvam also accepts `mulaw` directly; `SARVAM_ENCODING=mulaw` switches to that with no conversion.
- Sarvam: about 250 ms of audio per `audio_input` message (4,000 bytes of PCM) — this stays well under the 16,000-byte frame cap the docs give for `stream_type=fast`.
- Sarvam: endpointing is the default `vad`, so finals arrive when the speaker pauses. The `flush` message only works with `endpointing=manual`, so it isn't used. On close the client sends `{"event":"end"}`.
- Sarvam: auth uses the `Api-Subscription-Key` header — per the "Instructions for AI agents" page.
- Sarvam: used raw `ws`, not the `sarvamai` SDK — the SDK (1.1.23) wraps the legacy endpoint plus a reconnecting socket, and raw `ws` matches the existing Deepgram class and is easy to test.
- Vertex default model `gemini-3.8-flash` — `gemini-2.5-flash` was retired on 2026-10-20 according to the model-versions page; 3.8 Flash is the current GA Flash and is listed for Asia Pacific (Mumbai). It can be changed with `VERTEX_MODEL`.
- Vertex default location `asia-south1` (Mumbai) — the model is listed there; `VERTEX_LOCATION=global` also works.
- Public endpoints fail closed: no `ADMIN_KEY` means the main dashboard shows demos only, and no `TWILIO_AUTH_TOKEN` means `/voice` returns 403. The `/media` token goes in a `<Parameter>` because Twilio does not support query strings on `<Stream url>`.
- When several families share a parent number, the oldest sign-up gets the call unless only a newer one has just reported it. When the caller ID matches no family and several families have a call waiting, the stream stays unpaired. Both avoid showing a call to the wrong family.
- Kavach now calls the parent's phone to join a protected call (owner's request), so the parent needs no ISD or
  balance. The app answers that call by its caller ID and merges it; dialling out is still a switch in settings.
  Twilio ends each such call after 3 minutes (`JOIN_MAX_SECONDS`), after which only on-device signals continue: a
  scam that starts later is missed. Daily limits (20 per number, 50 in total) and +91 only, because sign-up does
  not verify numbers. Twilio trial accounts want a key press first, so the app presses 1 until audio arrives.
  Needs call waiting, and the carrier must pass Kavach's caller ID and allow conferences: untested on a real phone.
- The app is a full phone app, not only a big keypad: once Kavach is the default phone app it replaces everything the old
  one did. It uses Android's own call log, contacts and block list. Adding and editing contacts opens the contacts app.
- Call-log and contact-writing permissions are asked for but not required: protection must not depend on them.
- History hides Kavach's line, and overlapping entries for one caller, which joining creates. "Scam call stopped" labels
  come from results kept on the phone.
- Hold, Add call and Merge are off while Kavach is joining, because joining uses the same Android calls.
- The incoming-call notification uses Android's call style, but Android 15 sometimes drops it silently (seen on the
  emulator; the phone would not ring). The app checks after 0.4 s and sends a plain one instead. `ui-check.sh` tests this.
- The AI judge decides whether a call is a scam; the word rules no longer cut on "OTP" alone, because delivery agents and
  cab drivers ask for one too (this changes PLAN.md 5.4). AI models can invent things, so: every AI quote is looked up in
  the transcript and dropped if nobody said it; the AI alone cannot cut (the rules must have seen something, or a second
  check must agree); strong rule hits still show a caution if the AI says safe; and if the AI fails, the rules cut only on
  a secret or remote app plus a scam story. `npm run eval` plays 16 realistic calls to the real AI.
- Public demo calls now use the AI judge. Their scripts never change, so its answers are remembered and cost little.
- Icons are Google's Material Symbols (Apache 2.0), copied in as drawables. The app colour is now teal; orange read as a warning.
- The dashboard is React + Mantine in `dashboard/`. Its build is committed in `server/public`, so the server and the
  Cloudflare deploy need no build step. Run `npm run build` in `dashboard/` after changing it.
- There is no Android SDK on the owner's PC, so `.github/workflows/ui-check.yml` runs the app on an emulator with made-up
  data and keeps screenshots.
- Live speech-to-text is Gemini on the existing Vertex key (`STT_PROVIDER=gemini`), because on 25 Dec 2026 Sarvam refused a
  real call with `quota_exceeded`. Call audio now goes to Google as well as the transcript. The call is cut at pauses into
  3-8 s pieces and silence is never sent, because Gemini invented words for it. Set it back to `sarvam` once it has credits.
- While testing, the live server allows 15 sign-ups a day per alert number instead of 3, because every reinstall is a
  new sign-up. Put it back to 3 before launch (`SIGNUP_PER_NUMBER_DAY` in `server/wrangler.jsonc`).
- Setup was cut to three screens at the owner's request (replaces PLAN.md 4.3): allow, then SIM + child's number,
  then done. Names, PIN, test call and the separate spoken consent screen are gone; consent is now the button that
  turns protection on, with the text above it. The parent's number is read from the SIM and asked for only when the
  SIM does not report it. The child's number is not verified (no OTP yet). Calls on the other SIM get
  on-device signals only, because the Kavach line can only be merged on the SIM that has the call.
  The server address can no longer be edited in the app: build with `KAVACH_SERVER_URL`.
- On Cloudflare the AI judge uses Vertex's `global` endpoint: `gemini-3.8-flash` returned 404 in `asia-south1` for the project in use. Transcripts sent to the AI may therefore be processed outside India.
- Cloudflare hosting uses one Durable Object for everything: pairing a Twilio stream with a family needs all calls in one place, and a single object kept awake all day stays inside the free plan's daily duration (10,800 of 13,000 GB-s). Many families at once would need one object per family.
- On Cloudflare only families and sign-up counts are written to SQLite. Transcripts stay in memory; an alarm keeps the object awake for 24 h after the last call so the family can still read them.
- Sign-up is rate-limited, not verified: checking phone ownership needs a code step in the Android app.
- Vertex express mode (`VERTEX_API_KEY`) uses the global endpoint `https://aiplatform.googleapis.com/v1/publishers/google/models/MODEL:generateContent` with the `x-goog-api-key` header — per the express-mode overview. Note: that page's express-mode model list did not include 3.8 Flash yet; if express mode rejects the model, set `VERTEX_MODEL=gemini-3-flash-preview`.
- Vertex: `thinkingConfig.thinkingLevel=LOW` (configurable with `VERTEX_THINKING_LEVEL`) — Gemini 3+ uses `thinking_level`, and `thinkingBudget` is deprecated and returns 400 on newer models. LOW keeps latency down on a live call.
- Vertex: `responseMimeType: application/json`, with no `responseSchema` — the docs warn that the schema's property order must match the prompt; the existing prompt already describes the JSON, and `extractJson`/`clampResult` still guard the output.
- Service-account auth uses `google-auth-library` (only loaded when `VERTEX_API_KEY` is not set).
- WhatsApp: alerts are free-form text. Twilio's docs say free-form messages only reach a user within 24 h of that user messaging the sandbox (and a sandbox join lasts 3 days). Mitigation: a `/whatsapp/incoming` webhook replies "Kavach is active", so the child can re-open the window by sending "hi"; also `ALERT_CHANNEL=both` sends SMS too. This is in the morning checklist.
- WhatsApp sandbox sends at most 1 message per 3 s — the alert sender spaces messages 3.1 s apart when `TWILIO_FROM` is the sandbox number.
- Families are stored in a JSON file (`DATA_DIR/families.json`), written atomically (tmp file + rename) — as the plan says; no database.
- Device tokens and dashboard view keys are random 32-byte hex, compared with timing-safe equality.
- Auto-cut rule implemented exactly as §5.4: level scam AND (critical rule hit OR AI risk ≥ 85 OR remote_app_foreground). Never on caution; never on test calls.
- Signal scores are folded in as a separate "signals" score: remote app floor 80; banking app +20; >20 min +15; >45 min +25 (these two don't stack, the larger applies).

## Android
- AGP 9.5.3 + Gradle 9.9.4 + Kotlin 2.4.21 (Compose compiler plugin), compileSdk/targetSdk 37 — the latest stable versions on Google Maven / the SDK repository today. AGP 9 has built-in Kotlin, so there is no kotlin-android plugin (per the AGP 9 release notes).
- Settings are stored in plain app-private SharedPreferences, not EncryptedSharedPreferences — androidx.security-crypto is deprecated; the plan allows "DataStore if simpler". The device token only grants access to this family's data on the Kavach server.
- WebSocket via OkHttp — the standard, well-tested choice; no push service needed.
- Recent calls screen skipped — the plan allows this when time is short.
- `screen_unlocked_many_times` signal skipped — optional in the plan.
- Merge logic is in a pure-Kotlin state machine (`core/MergeStateMachine.kt`) behind a `CallHandle` interface, so it is JVM-unit-testable without a phone.

## Doc URLs used
- Sarvam Realtime STT: https://docs.sarvam.ai/api-reference/speech-to-text/transcribe/realtime/ws.md
- Sarvam agent rules (auth header, models): https://docs.sarvam.ai/api/developer-tools/build-with-ai.md
- Vertex express mode: https://cloud.google.com/vertex-ai/generative-ai/docs/start/express-mode/overview
- Vertex model versions / retirement: https://cloud.google.com/vertex-ai/generative-ai/docs/learn/model-versions
- Vertex locations: https://cloud.google.com/vertex-ai/generative-ai/docs/learn/locations
- Vertex Gemini 3.8 Flash: https://cloud.google.com/vertex-ai/generative-ai/docs/models/gemini/3-8-flash
- Vertex JSON output: https://cloud.google.com/vertex-ai/generative-ai/docs/multimodal/control-generated-output
- Vertex thinking: https://cloud.google.com/vertex-ai/generative-ai/docs/thinking
- Twilio Media Streams: https://www.twilio.com/docs/voice/media-streams and https://www.twilio.com/docs/voice/media-streams/websocket-messages
- Twilio `<Stream>` TwiML: https://www.twilio.com/docs/voice/twiml/stream
- Twilio WhatsApp sandbox: https://www.twilio.com/docs/whatsapp/sandbox ; API: https://www.twilio.com/docs/whatsapp/api
- Android InCallService: https://developer.android.com/reference/android/telecom/InCallService
- Android Call (conference, mergeConference, hold): https://developer.android.com/reference/android/telecom/Call
- Android TelecomManager.placeCall: https://developer.android.com/reference/android/telecom/TelecomManager
- Android RoleManager: https://developer.android.com/reference/android/app/role/RoleManager
- Android TelephonyManager.isEmergencyNumber: https://developer.android.com/reference/android/telephony/TelephonyManager
- AGP 9 / built-in Kotlin: https://developer.android.com/build/releases/agp-9-0-0-release-notes and https://developer.android.com/build/migrate-to-built-in-kotlin
