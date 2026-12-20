# Kavach — an AI that sits on the call and stops the scam

Kavach joins a phone call from an unknown number, listens live, and the moment
the caller asks for an OTP, threatens a "digital arrest", or pushes a remote-access
app, it:

1. **beeps a warning into the call** so the parent hears it immediately,
2. **WhatsApps the parent** a plain warning in Hindi or English ("don't share any OTP, hang up"),
3. **WhatsApps the son/daughter** what is happening, with the exact words that gave it away,
4. shows everything live on a dashboard: transcript, risk meter, and *why* it was flagged.

It works with **any phone** — including the basic Android or feature phone most parents use —
because the parent just merges the call with the Kavach number. No app on the parent's phone.

---

## How it works

```
Scammer ──call──▶ Parent's phone ──"Add call" + "Merge"──▶ Kavach number (Twilio)
                                                               │  live audio (8 kHz µ-law)
                                                               ▼
                                                     Kavach server (this repo)
                                         ┌───────────────────┼────────────────────┐
                                         ▼                   ▼                    ▼
                                Deepgram live STT     Red-flag rules        AI judge (Claude)
                                (Hindi/English mix)   (instant, offline)    (explains + scores)
                                         └───────────────────┼────────────────────┘
                                                     risk 0–100, never drops mid-call
                                                               │
                                ≥40 caution: soft beep    ≥70 scam: 3 beeps + WhatsApp
                                                               ▼
                                         Parent + family on WhatsApp · Live dashboard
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
npm test                 # 19 tests
npm run simulate         # replays 4 sample calls in the terminal
npm start                # dashboard at http://localhost:3000
```

On the dashboard click a demo call ("Mumbai Police" digital arrest, "Bank" KYC + OTP,
Electricity cut + AnyDesk in Hindi, and a **genuine** clinic reminder that stays safe).
Without keys it runs on the rules and shows the WhatsApp messages as a preview.

## Turn on the live phone line

1. `cp .env.example .env` and fill in:
   - `DEEPGRAM_API_KEY` (free credits at deepgram.com) — live speech-to-text
   - `ANTHROPIC_API_KEY` — the AI judge
   - Twilio `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`
   - `PARENT_NAME`, `PARENT_PHONE`, `FAMILY_CONTACTS=Name:+91...`
2. Expose the server: `npx ngrok http 3000`, put the https URL in `PUBLIC_URL`.
3. Buy a Twilio voice number. Under **A call comes in** set *Webhook* → `https://<PUBLIC_URL>/voice` (HTTP POST).
4. WhatsApp alerts: join the Twilio WhatsApp sandbox from the parent's and your phone
   (send the join code to +1 415 523 8886). `TWILIO_FROM=whatsapp:+14155238886`.
5. Test: call your mobile from another phone, tap **Add call**, dial the Kavach number,
   tap **Merge**. Read out one of the sample scripts and watch the dashboard.

Notes:
- Speech-to-text language: `DG_LANGUAGE=multi` handles mixed Hindi/English where your
  Deepgram plan supports it with phone audio; if not, use `hi` or `en-IN`.
- Twilio trial accounts play a short notice at the start of each call; upgrading removes it.
- Dialling a US Twilio number from India costs ISD rates. For an Indian product, move the
  number to an Indian telephony provider that offers live audio streaming (e.g. Exotel or Plivo);
  only `src/twilio-media.js` changes.

---

## Project map

| File | What it does |
|---|---|
| `src/server.js` | Web server: Twilio webhook `/voice`, audio socket `/media`, dashboard socket `/live`, demo API |
| `src/twilio-media.js` | Receives call audio from Twilio, sends it to speech-to-text, plays beeps back |
| `src/stt/deepgram.js` | Live speech-to-text over WebSocket |
| `src/analyzer/rules.js` | Red-flag rules for Indian scams (English, Hindi, Hinglish) |
| `src/analyzer/llm.js` | AI judge prompt and JSON parsing |
| `src/analyzer/session.js` | One call: transcript, risk, levels, when to ask the AI |
| `src/guardian.js` | Turns level changes into beeps, WhatsApp alerts and dashboard updates |
| `src/alerts.js` | WhatsApp/SMS via Twilio, the parent and family messages |
| `src/audio/mulaw.js` | Generates the warning beep in phone audio format |
| `src/demo.js`, `samples/` | Demo calls replayed as if live |
| `public/` | Dashboard |

---

## Responsible AI

- **The parent stays in control.** Kavach never hangs up or blocks anything; it warns.
- **Explains every alert** with the exact words that triggered it — no black-box "scam!".
- **No audio is stored.** Audio goes straight to speech-to-text; transcripts live in memory
  for the dashboard and are gone when the server restarts.
- **Consent.** The parent adds Kavach to their own call. Check local rules before
  monitoring calls you are not part of.
- **Does not over-flag.** A genuine clinic reminder, a delivery asking for a pin code, or
  "police station ke paas milte hain" stay safe (see `test/rules.test.js`).
- **Degrades safely.** If the AI or speech service fails, the rules keep working.

## What's next

- Indian languages beyond Hindi (Kannada, Tamil, Telugu, Bengali, Marathi) via an Indian STT provider.
- Ring the son/daughter automatically and conference them into the call.
- Auto-join: carrier-level call forwarding for unknown numbers, so the parent does nothing.
- Learn new scam scripts from reports on the National Cyber Crime portal (1930).
