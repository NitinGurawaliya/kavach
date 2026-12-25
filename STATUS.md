# Status — overnight build (finished 21 Dec 2026, early morning IST)

All 7 milestones are done and committed **locally** (there is no GitHub remote in this session,
so nothing was pushed). The APK **was built in this session** (`android/app/build/outputs/apk/debug/app-debug.apk`,
also sent as `app-debug.apk`).

**Update 25 Dec 2026:** the server's public endpoints are locked down (admin key for the main dashboard,
Twilio signatures, one-time stream tokens, sign-up limits); 48/48 server tests green. See "Security" in
`server/README.md`. Sign-up still does not verify phone ownership.

The server also runs on Cloudflare's free plan (Durable Object + SQLite). `npm run cf:test` passes on the
local Cloudflare runtime with a fake Sarvam server; not yet tried with real keys or a real call.

Kavach now calls the parent's phone to listen (3-minute limit) instead of the phone dialling a US number. Tested
only against fake Twilio servers.
**Works end to end on a real phone (Jio, 25 Dec 2026, 10:42 PM):** an unknown caller asked for a bank OTP; Kavach
joined 7.5 s after the parent answered, cut the call at 22 s, and Twilio accepted the WhatsApp alerts. Joined on 4 of
4 calls since the fix that keeps protecting after Android replaces the call objects. Known limits: the caller is on
hold for about 5 s while joining, and hears a network announcement; earlier, Jio twice did not deliver Kavach's call
(the app now asks up to 3 times). Speech-to-text is Gemini because Sarvam has no credits. The cut was decided by the
rules before the AI judge answered; ordinary calls that mention an OTP are not yet tried on a phone.

The app was then rebuilt as a full phone app and the dashboard with React and Mantine. The app's screens, answering,
hold, mute, keypad and ending a call were checked on an emulator (`ui-check.yml` keeps the screenshots). Merge, switching
between two calls, Bluetooth and the SIM picker have not been tried with real calls, and the joining flow has not been
repeated on a real phone since the rebuild.

The emulator also showed Android 15 silently dropping the new incoming-call pop-up, so the phone would not have rung. Fixed
with a plain backup notification, and tested by dropping the first one on purpose.

Setup in the app is now: allow, pick the SIM, enter the child's number, done (see DECISIONS.md). The setup steps
further down describe the old, longer flow. Not yet tried on a real phone.

## What works (verified here)

| Area | How it was verified |
|---|---|
| Server: all 19 original tests + 21 new ones, **40/40 green** | `cd server && npm test` |
| Sarvam STT client (µ-law → PCM16, 8 kHz connection params, ~250 ms chunks, message parsing, `end`) | unit tests with fixture JSON + a fake socket (`test/providers.test.js`) |
| Gemini on Vertex (express-mode + service-account endpoints, JSON mode, thinking level, thought parts skipped, HTTP errors fall back to rules) | unit tests with a fixture response |
| Families, registration, atomic JSON store, device tokens, view keys | `test/family.test.js` |
| Pairing a Twilio stream: by From, by recent `/api/calls/start`, unpaired | `test/family.test.js` |
| Signal scoring, auto-cut rule (cuts only when near-certain, never on caution/test/contacts) | `test/decisions.test.js`, `test/family.test.js` |
| `/app` WebSocket sends `risk` and `cut`; signals-only remote-app cut | `test/family.test.js` |
| Full flow: register → call start → fake Twilio stream → scam → `cut` to fake app → child alert (dry-run) | test + `npm run simulate:full` |
| Android: `./gradlew assembleDebug testDebugUnitTest lintDebug` succeeds | run here with AGP 9.5.3 / SDK 37.2 |
| Android unit tests **13/13 green**: E.164 + "is unknown", merge state machine (method a/b/c, hold if needed, 8 s timeout fail-safe, Kavach line never answers, Kavach drops, protected call ends, `placeCall` throws), server message parsing, package lists | `app/src/test/…` |
| APK manifest: no READ_SMS / RECEIVE_SMS / notification-listener / accessibility; `<queries>` for specific packages only, no QUERY_ALL_PACKAGES | `aapt2 dump badging` |

## Not verified (needs a real phone, carrier or real API keys)

Nothing below has run on a real device or against a real API. The code follows each official doc
(URLs in DECISIONS.md), but **expect to debug on the phone**.

- **Everything on a real phone** (no KVM here, so no emulator either): setup flow, dialer role
  prompt, incoming full-screen notification + ringtone, in-call screen, mute/speaker, keypad,
  contacts, Hindi TTS voice availability, per-app Hindi locale, cut screen.
  Files: `android/app/src/main/java/app/kavach/guard/ui/*`, `telecom/Notifications.kt`.
- **Auto-merge on a real carrier**: whether `conference()` / `mergeConference()` work, and how
  long Telecom takes. This is the biggest unknown. Files: `core/MergeStateMachine.kt`,
  `telecom/ProtectionController.kt`, `telecom/KavachInCallService.kt`.
- **Foreground service start from the InCallService** under Android 14+ background-start rules
  (it's wrapped in try/catch and logs to the debug log). File: `telecom/CallService.kt`.
- **Usage-access foreground-app detection** (`ACTIVITY_RESUMED` events) on the phone's Android
  version. File: `signals/SignalSampler.kt`.
- **Package names** in `core/AppPackages.kt` were written from memory, not checked against the Play
  Store: especially PNB ONE (`com.pnb.pnbone`) and Bank of Baroda (`com.bankofbaroda.mconnect`).
- **Sarvam realtime with a real key** (auth header, `saaras:v4` + `codemix` on the realtime endpoint,
  latency of finals on 8 kHz audio). File: `server/src/stt/sarvam.js`.
- **Vertex with a real key**: `gemini-3.8-flash` in express mode wasn't on the express-mode model
  list when I read it; if you get a 404/400, set `VERTEX_MODEL=gemini-3-flash-preview` (express) or
  use a service account. File: `server/src/analyzer/vertex.js`.
- **Twilio**: the real `/voice` webhook → `/media` stream with Sarvam, beeps played back, WhatsApp
  delivery (24-hour window!). Files: `server/src/twilio-media.js`, `server/src/alerts.js`.
- **GitHub Actions workflow** (`.github/workflows/android.yml`): written, never run.

## Stubbed / skipped on purpose
- Recent calls screen: skipped (allowed by the plan).
- `screen_unlocked_many_times` signal: skipped (optional).
- Settings are in plain app-private SharedPreferences, not EncryptedSharedPreferences (see DECISIONS.md).
- WhatsApp alerts are free-form text (no approved templates), so they need the 24-hour window.

## Morning checklist

1. **Get the APK.** Use the `app-debug.apk` I sent. Or rebuild: push the repo to GitHub
   (`git remote add origin … && git push -u origin main`) and download the `kavach-debug-apk`
   artifact from the latest Actions run, or locally run `cd android && ./gradlew assembleDebug`
   (needs SDK `platforms;android-37.2` + `build-tools;37.0.0`).
   ⚠️ The APK I built has the default server URL `https://CHANGE-ME.example.com`, so type your
   real URL under **Advanced** on the setup "Who is who" screen. Or rebuild with
   `kavach.serverUrl=https://…` in `android/local.properties`.
2. **Deploy the server.**
   - Render: New → Blueprint → this repo (`server/render.yaml`). Set `PUBLIC_URL`, `KAVACH_LINE_NUMBER`,
     `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `SARVAM_API_KEY`, `VERTEX_API_KEY` (or the service-account
     vars) in the dashboard. The disk keeps `families.json` (needs a paid plan; on a free plan
     families are lost on every deploy, so re-run setup).
   - Or local: `cd server && cp .env.example .env` (fill it in), `npm ci && npm start`,
     `npx ngrok http 3000`, put the ngrok https URL in `PUBLIC_URL`, restart.
   - Check `https://SERVER/api/status`: `speechToText: true`, `aiJudge: true`, `kavachLine: true`.
3. **Twilio.** Phone Numbers → your number → *A call comes in* → Webhook
   `https://SERVER/voice` (HTTP POST). `KAVACH_LINE_NUMBER` must be this number in E.164.
   WhatsApp sandbox: your phone sends the join code to +1 415 523 8886, then **send "hi" to the
   sandbox** (this opens the 24 h window; repeat daily). Optional: sandbox "When a message comes
   in" → `https://SERVER/whatsapp/incoming`.
4. **Install on the test Android phone** (allow "install unknown apps"), open Kavach, run setup:
   details (server URL under Advanced) → consent (Hindi voice) → make Kavach the phone app →
   permissions + Usage access → Connect (you should get the WhatsApp welcome with the dashboard
   link) → Test protection (dashboard shows "Test call from {parent}") → PIN → Done.
5. **Merge test.** Long-press the green shield bar → PIN → **Merge test**. Enter a second phone's
   number, call it, answer on the second phone. Watch the steps: Kavach line placed → added →
   ACTIVE → method a/b/c → MERGED or FAILED (+ fail-safe). The same log is on the family
   dashboard (bottom, "Phone debug log"). If it fails, send a screenshot of the log (or **Debug log → Share log**).
6. **Real flow.** From the second phone (not a saved contact), call the test phone, answer, and read
   `server/samples/digital-arrest-otp.json` (or `bank-otp.json`, `electricity-anydesk.json`).
   Watch the family dashboard, the WhatsApp alerts, the amber/red banner on the test phone, and the
   auto-cut + Hindi voice when the OTP is asked for. Also try signals-only: switch auto-merge off in
   settings, call again, open AnyDesk (if installed) during the call → it should be cut.
7. **Untested or stubbed, with file paths:** see "Not verified" and "Stubbed / skipped" above.
