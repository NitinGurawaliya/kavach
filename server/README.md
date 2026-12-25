# Kavach — an AI that sits on the call and stops the scam

Kavach joins a phone call from an unknown number, listens live, and the moment
the caller asks for an OTP, threatens a "digital arrest", or pushes a remote-access
app, it:

1. **beeps a warning into the call** so the parent hears it immediately,
2. **WhatsApps the parent** a plain warning in Hindi or English ("don't share any OTP, hang up"),
3. **WhatsApps the son/daughter** what is happening, with the exact words that gave it away,
4. shows everything live on a dashboard: transcript, risk meter, and *why* it was flagged.

Since the Android app (`../android`), the parent does nothing at all: Kavach is the parent's
**default phone app**, and when they answer an unknown number it **merges the Kavach line into the
call automatically**, sends on-phone signals (banking app / AnyDesk opened during the call, call
length), shows warnings on screen, and **cuts the call when a scam is near-certain**, telling the
parent why in Hindi. Without the app, the parent can still merge the Kavach number by hand.

---

## How it works

```
Scammer ──call──▶ Parent's phone (Kavach = default dialer)
                     │ parent answers an unknown number
                     ├── POST /api/calls/start, wss /app (live link), signals every 5 s
                     └── auto "Add call" + "Merge" ──▶ Kavach line (Twilio number)
                                                          │ live audio (8 kHz µ-law), /voice -> /media
                                                          ▼
                                                Kavach server (this folder)
                              ┌─────────────────────────┼──────────────────────────┐
                              ▼                         ▼                          ▼
                   Sarvam live STT (codemix)   Red-flag rules (instant)   AI judge (Gemini on Vertex)
                              └─────────────────────────┼──────────────────────────┘
                              risk 0–100 (+ device signals), never drops mid-call
                                                         │
     ≥40 caution: app banner, soft beep, WhatsApp heads-up to the child
     ≥70 scam: red banner, 3 beeps, WhatsApp child + parent
     scam AND two checks agree (AI ≥ 85 with real quotes + scam phrases; see DECISIONS.md), or AnyDesk on screen: app cuts the call
```

**Two layers of detection, on purpose**

- **Red-flag rules** (`src/analyzer/rules.js`): instant, explainable, work in English,
  Devanagari Hindi and romanised Hinglish. Asking for an OTP, PIN/CVV or a remote app
  is enough on its own. Combinations real callers never make (police + "don't tell anyone",
  arrest threat + money) are boosted.
- **AI judge** (`src/analyzer/llm.js`): reads the whole conversation, catches scams the rules
  miss (investment, job, new scripts), writes the warning in simple Hindi and English, and
  quotes the exact words that are red flags. If it is slow or down, the rules still protect.

The risk only goes **up** during a call, so a scammer who calms down can't clear the warning.

---

## Run it in 2 minutes (no keys needed)

```bash
npm install
npm test                 # 49 tests
npm run simulate         # replays the sample calls in the terminal (rules only)
npm run simulate:full    # the whole app + Twilio flow, ending in an auto-cut
npm start                # dashboard at http://localhost:3000
```

On the dashboard click a demo call ("Mumbai Police" digital arrest, "Bank" KYC + OTP,
Electricity cut + AnyDesk in Hindi, and a **genuine** clinic reminder that stays safe).
Without keys it runs on the rules and shows the WhatsApp messages as a preview.

## Turn on the live phone line

1. `cp .env.example .env` and fill in:
   - `SARVAM_API_KEY` — live speech-to-text (`STT_PROVIDER=sarvam`, default). Deepgram still works with `STT_PROVIDER=deepgram`. `STT_PROVIDER=gemini` uses the Vertex key instead; words arrive a few seconds later.
   - AI judge (`LLM_PROVIDER=vertex`, default): either `VERTEX_API_KEY` (Vertex AI express mode),
     or a service account: `GOOGLE_APPLICATION_CREDENTIALS=/path/key.json` + `VERTEX_PROJECT`
     (+ `VERTEX_LOCATION`, default `asia-south1`). Model `VERTEX_MODEL` (default `gemini-3.8-flash`).
     Anthropic still works with `LLM_PROVIDER=anthropic`.
   - Twilio `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, and `KAVACH_LINE_NUMBER` (your Twilio voice number, E.164).
   - `PARENT_NAME`, `PARENT_PHONE`, `FAMILY_CONTACTS` are only for calls without the app; app
     families register themselves (`POST /api/families`, stored in `DATA_DIR/families.json`).
2. Expose the server:
   - **Local + ngrok**: `npm start`, then `npx ngrok http 3000`, put the https URL in `PUBLIC_URL` and restart.
   - **Render**: `render.yaml` is a blueprint (Node 20, `npm start`, health check `/api/status`,
     a disk for `families.json`). Set the secret env vars in the Render dashboard.
3. Buy a Twilio voice number. Under **A call comes in** set *Webhook* → `https://<PUBLIC_URL>/voice` (HTTP POST).
4. WhatsApp alerts: the child joins the Twilio WhatsApp sandbox (send the join code to +1 415 523 8886),
   `TWILIO_FROM=whatsapp:+14155238886`. **Free-form WhatsApp messages only arrive within 24 h of the
   child last messaging the sandbox**, and a sandbox join lasts 3 days. Set the sandbox's
   "When a message comes in" webhook to `https://<PUBLIC_URL>/whatsapp/incoming`, and have the child
   send "hi" daily, or use `ALERT_CHANNEL=both` with `TWILIO_SMS_FROM` for SMS too.
5. Build the app with `kavach.serverUrl=https://<PUBLIC_URL>` in `android/local.properties`
   (or type the URL under *Advanced* in setup), install it, run setup.

### Or host it free on Cloudflare

The same app also runs on Cloudflare's free plan: a Worker plus one Durable Object, with families in its
built-in SQLite database. The free plan covers about 11 hours of live calls a day. Needs Node 22.19+.

```bash
npx wrangler login
npm run cf:deploy                             # prints https://kavach.<you>.workers.dev
npx wrangler secret put SARVAM_API_KEY        # asks for the value; repeat for each key:
# VERTEX_API_KEY TWILIO_ACCOUNT_SID TWILIO_AUTH_TOKEN KAVACH_LINE_NUMBER ADMIN_KEY
```

- Use that address in step 3 (Twilio webhook) and step 5 (app). `PUBLIC_URL` is not needed.
- Instead of `VERTEX_API_KEY` you can store a whole service-account JSON as `VERTEX_SERVICE_ACCOUNT_JSON`
  (PowerShell: `Get-Content -Raw key.json | npx wrangler secret put VERTEX_SERVICE_ACCOUNT_JSON`).
- Call history and transcripts stay in memory for 24 h after the last call, or until the next deploy.
- `npm run cf:test` plays the whole flow on Cloudflare's runtime on your computer; `npm run cf:dev` runs it.

### App API (all but registration need `Authorization: Bearer <deviceToken>`)

| Endpoint | What |
|---|---|
| `POST /api/families` | setup: child/parent names and numbers, language, consentAt → `{familyId, deviceToken, kavachLineNumber, viewKey, dashboardUrl}`; WhatsApps the child a welcome |
| `POST /api/calls/start` | parent answered an unknown number `{otherNumber, test?}` → `{callId}` |
| `POST /api/calls/join` | `{callId}` → Kavach calls the parent's phone; the app answers and merges it. 3-minute limit; up to 3 tries per call |
| `POST /api/calls/signal` | `{callId, signals:{call_duration_min, banking_app_foreground, remote_app_foreground, remote_app_installed_during_call, foreground_app}}` |
| `POST /api/calls/note` | merge result `{callId, event:'merged'|'merge_failed', detail}` |
| `POST /api/calls/end` | `{callId}` |
| `POST /api/debug/log` | `{entries:[{t, msg}]}` from the phone's debug log |
| `wss /app?token=…` | server → app: `{"type":"risk",…}` `{"type":"cut",…}` and `{"type":"joined"}` (audio is arriving) |
| `GET /f/{familyId}?k={viewKey}` | the family's dashboard (calls, signals, cuts, phone debug log) |

**Pairing** a Twilio call to a family: a call Kavach made itself belongs to the call it was made for; else by `From` = the family's parent phone; else the most recent
`/api/calls/start` (any family) in the last 30 s with no Twilio leg; else it's shown as "Unpaired call".

Notes:
- Twilio trial accounts play a short notice at the start of each call; upgrading removes it.
- By default Kavach calls the parent's phone, so the parent pays nothing; you pay Twilio about $0.054 a minute
  for an Indian mobile. Twilio must allow calls to India (Voice → Settings → Geo permissions), and a trial
  account only calls verified numbers. Limits: `JOIN_*` in `.env.example`.
- Dialling a US Twilio number from India costs ISD rates. For an Indian product, move the
  number to an Indian telephony provider that offers live audio streaming (e.g. Exotel or Plivo);
  only `src/twilio-media.js` changes.

---

## Project map

| File | What it does |
|---|---|
| `src/app.js` | All routes and sockets: Twilio webhook `/voice`, audio `/media`, dashboard `/live`, app and demo API |
| `src/server.js` | Runs the app on Node |
| `src/cloudflare/`, `wrangler.jsonc` | Runs the app on Cloudflare: Durable Object, SQLite storage, WebSocket adapter |
| `src/twilio-media.js` | Receives call audio from Twilio, sends it to speech-to-text, plays beeps back |
| `src/join.js` | Calls the parent's phone during a protected call, and hangs up |
| `public/` | The built dashboard. Source: `../dashboard` (React, Mantine); `npm run build` there writes here |
| `src/stt/sarvam.js`, `src/stt/deepgram.js`, `src/stt/gemini.js` | Live speech-to-text (Sarvam default) |
| `src/analyzer/vertex.js` | Gemini on Vertex AI (express-mode key or service account) |
| `src/analyzer/signals.js`, `src/analyzer/autocut.js` | Device-signal scoring, the near-certain auto-cut rule |
| `src/store.js`, `src/calls.js`, `src/devices.js` | Families (JSON file), protected calls + Twilio pairing, app live link |
| `src/analyzer/rules.js` | Red-flag rules for Indian scams (English, Hindi, Hinglish) |
| `src/analyzer/llm.js` | AI judge prompt, provider switch and JSON parsing |
| `src/analyzer/session.js` | One call: transcript, risk, levels, when to ask the AI |
| `src/guardian.js` | Turns level changes into beeps, WhatsApp alerts and dashboard updates |
| `src/alerts.js` | WhatsApp/SMS via Twilio, the parent and family messages |
| `src/audio/mulaw.js` | Generates the warning beep in phone audio format |
| `src/demo.js`, `samples/` | Demo calls replayed as if live |
| `src/simulate-full.js` | `npm run simulate:full`: the whole app + Twilio flow, no phone needed |

---

## Security

- **Main dashboard:** real calls show only at `/#key=ADMIN_KEY`; without the key it shows demo calls.
  Families use their own `/f/{familyId}?k=…` link.
- **Twilio:** `/voice` and `/whatsapp/incoming` check Twilio's signature with `TWILIO_AUTH_TOKEN`, so
  `PUBLIC_URL` (not used on Cloudflare) must match the webhook URL exactly (a mismatch gives 403 and a log line with the expected
  URL). `/media` needs the one-time token that a verified `/voice` hands out.
- **Sign-up** is limited per IP, per alert number and in total (`SIGNUP_*`). The limits are in memory and
  reset on restart (on Cloudflare they are kept in SQLite).
- **Calls Kavach makes** go only to the family's own number, in `JOIN_PREFIXES` countries, only during a protected
  call, with daily limits.
- **Phone logs** of every family can be read with the admin key (`GET /api/admin/logs`), to debug merging.
- **Not done:** sign-up does not verify that the person owns the phone numbers they enter.

---

## Responsible AI

- **Cuts only when near-certain.** Kavach hangs up only when the level is scam *and* there is an
  OTP/PIN/card or remote-app request, an AI risk ≥ 85, or a remote-control app on screen. Otherwise
  it warns. It never touches saved contacts, outgoing or emergency calls, or test calls.
- **Consent.** The app asks the parent, out loud in Hindi, before protecting anything.
- **Explains every alert** with the exact words that triggered it — no black-box "scam!".
- **No audio is stored.** Audio goes straight to speech-to-text; transcripts live in memory
  for the dashboard and are gone when the server restarts.
- Check local rules before monitoring calls; Kavach only joins calls on the consenting parent's own phone.
- **Does not over-flag.** A genuine clinic reminder, a delivery asking for a pin code, or
  "police station ke paas milte hain" stay safe (see `test/rules.test.js`).
- **Degrades safely.** If the AI or speech service fails, the rules keep working; if the merge
  fails, the app drops the Kavach line, takes the parent off hold and continues with on-phone signals.

## What's next

- Indian languages beyond Hindi (Kannada, Tamil, Telugu, Bengali, Marathi): Sarvam already supports them (`SARVAM_LANGUAGE`).
- Ring the son/daughter automatically and conference them into the call.
- Learn new scam scripts from reports on the National Cyber Crime portal (1930).
