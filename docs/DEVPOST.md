# Kavach — Devpost draft

> ⚠️ **Before submitting:** every line marked **[needs real-phone test]** has only been tested in
> simulation (unit tests, `npm run simulate:full`), not yet on a real phone and carrier. Remove the
> mark once it has been seen working, or soften the claim.

## Name
**Kavach** (कवच, "armour")

## Tagline
An AI phone app that protects parents from scam calls — set up once by their children.

## Inspiration
Our parents grew up trusting a phone call. Today India loses thousands of crores a year to phone
scams aimed at exactly them: "digital arrest" calls from fake Mumbai Police and CBI officers that
run for hours, "your KYC expired, tell me the OTP", "install AnyDesk so I can fix your account".
The person who would spot the scam (the son or daughter) is at work in another city. The person
on the call is alone, scared, and told not to tell anyone.

We wanted something the child sets up once, so the parent never has to learn anything — and that
understands *what is being said*, in Hindi and Hinglish, not just *who* is calling.

## What it does
- The child installs Kavach on the parent's Android phone and makes it the **default phone app**
  (big buttons, big Hindi text, keypad and contacts).
- When a call comes from a number that isn't a saved contact and the parent answers, Kavach
  **automatically adds the Kavach line and merges it into the call**. **[needs real-phone test]**
- The Kavach server transcribes the call live (**Sarvam**, Hindi/English/Hinglish codemix) and
  judges it with **instant red-flag rules** plus an **AI judge (Gemini on Vertex AI)**.
- Caution → an amber banner on the parent's screen, a soft beep in the call and a WhatsApp
  heads-up to the child with the exact words.
- Scam → red banner, three beeps, WhatsApp to the child and the parent.
- **Near-certain scam** (asked for an OTP/PIN/card, a remote-access app, or AI ≥ 85%, or AnyDesk is
  actually open on screen) → Kavach **cuts the call**, shows a full-screen red message and
  **speaks it in Hindi**: "यह कॉल धोखा थी, इसलिए काट दी गई। किसी को OTP या पैसे मत दीजिए।" — with a
  big button to call the son/daughter. **[needs real-phone test]**
- If merging isn't possible on that phone/carrier, Kavach **fails safe** (drops its line, takes
  the parent off hold) and keeps protecting with **on-phone signals**: a banking/UPI app or
  AnyDesk/TeamViewer opened during the call, very long calls with an unknown number.
  **[needs real-phone test]**
- The child has a **live family dashboard**: transcript, red flags, signals, cuts, alerts and the
  phone's own debug log.

## How we built it
- **Android (Kotlin, Jetpack Compose)** as the default dialer: `InCallService` with its own
  incoming/in-call UI, `RoleManager.ROLE_DIALER`, `TelecomManager.placeCall`, and
  `Call.conference()` / `mergeConference()` for the auto-merge. The merge is a small pure-Kotlin
  state machine behind a `CallHandle` interface so it is unit-tested without a phone (three merge
  methods in order, 8-second deadline, fail-safe). Foreground service of type `phoneCall`,
  `UsageStatsManager` for foreground-app signals, OkHttp WebSocket live link, Android
  TextToSpeech in hi-IN.
- **Twilio Programmable Voice + Media Streams**: the Kavach line answers with
  `<Connect><Stream>` and streams 8 kHz µ-law audio both ways (we play warning beeps back into the call).
- **Sarvam Realtime STT** (`saaras:v4`, `codemix` mode, 8 kHz on the connection): Hindi in
  Devanagari with English words in English — exactly how Indian scam calls sound.
- **Red-flag rules** in English, Devanagari Hindi and romanised Hinglish (OTP, PIN/CVV, AnyDesk,
  digital arrest, KYC block, courier seizure, secrecy pressure, money transfer…), each keeping the
  exact words as evidence.
- **Gemini on Vertex AI** (JSON output, low thinking level for latency) reads the whole conversation,
  catches what rules miss and writes the warning in simple Hindi and English.
- **Node.js server**: pairing of the Twilio leg to the right family, device signals folded into
  the risk, near-certain auto-cut rule, family dashboard, Twilio WhatsApp alerts.
- 40 server tests + 13 Android unit tests, and `npm run simulate:full`, which plays the whole
  flow (app registers → call starts → Kavach line streams → scam → cut → child alerted).

## AI & responsible use
- **Consent first**: the parent hears the consent text read aloud in Hindi and taps "हाँ, मैं सहमत
  हूँ". No consent → no protection.
- **No audio is stored**: audio goes straight to speech-to-text; transcripts live in memory for
  the dashboard.
- **Explains every flag** with the exact words that triggered it.
- **Cuts only when near-certain**; otherwise it warns. Never touches saved contacts, outgoing or
  emergency calls. Test calls never alert.
- **Risk never drops mid-call**, so a scammer who calms down can't clear a warning.
- **Fails safe**: a failed merge never leaves the parent on hold; if the AI or speech service is
  down, the rules and on-phone signals keep working.
- **Doesn't over-flag**: a genuine clinic reminder stays safe (tested).
- No SMS reading, no accessibility or notification-listener permissions (which Play Protect blocks
  in India anyway).

## Challenges
- **Android doesn't let any app hear call audio** — not even the default phone app. Our way
  around it: merge a second line into the call so the audio reaches us over the phone network.
- **Carrier merge differences**: some phones/carriers expose `conference()` on one call, some on
  the other, some only `mergeConference()` on an existing conference, some not at all (and VoLTE
  conferencing varies). We try all three in order, log every step to the dashboard, and fall back
  to signals-only. **[needs real-phone test on several carriers]**
- Live Hinglish transcription on 8 kHz phone audio, and a judge fast enough to act while the
  scammer is still talking.
- WhatsApp's 24-hour window: free-form alerts only reach the child if they've messaged us in the
  last 24 h; we support SMS as well.

## What's next
- A telecom partnership so the Kavach line is a local Indian number (or carrier-side forking of
  the audio), removing the merge step entirely.
- More Indian languages (Sarvam supports 22): Tamil, Telugu, Kannada, Bengali, Marathi…
- Approved WhatsApp templates for alerts outside the 24-hour window.
- iPhone: not possible yet — iOS doesn't allow a third-party default dialer to merge calls like this.

## How Kavach is different
Truecaller and Google's call screening mostly judge **who** is calling (spam lists, caller ID), or
only run on some phones. Scammers rotate numbers daily, and a fresh number with a polite voice
passes those checks. Kavach understands **what is being said** — in Hindi and Hinglish — alerts the
family **live** with the exact words, can **end the call** when it's certain, and works on any
Android phone where Kavach can be the phone app.

## Built with
Kotlin · Jetpack Compose · Android Telecom (InCallService, RoleManager) · Node.js · Express · ws ·
Twilio Voice / Media Streams / WhatsApp · Sarvam AI (saaras:v4) · Gemini on Vertex AI · OkHttp
