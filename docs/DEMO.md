# Kavach — demo video script (2–3 minutes)

Two phones on the table: **"Mummy's phone"** (Android, Kavach installed as the phone app)
and the **"scammer"** phone. A laptop shows the child's WhatsApp (web) and the Kavach family
dashboard side by side. Screen-record the laptop and film Mummy's phone from above.

> Before recording, run `npm run simulate:full` once and keep its output as a fallback B-roll in
> case a live call misbehaves. Every live step below still needs a real-phone test (see STATUS.md).

---

### 0:00 – 0:35 · The moment that matters (cold open, no intro)

| Time | Picture | Voice-over / sound |
|---|---|---|
| 0:00 | Mummy's phone rings: an unknown number. Big green **Answer** button. | *(ringtone)* |
| 0:04 | She answers. A green badge appears: **"🛡️ कवच इस कॉल की रक्षा कर रहा है"**. A short hold beep. | "Mummy picks up an unknown number. Kavach quietly merges its own line into the call. She doesn't have to do anything." |
| 0:10 | Scammer (read from `server/samples/digital-arrest-otp.json`): *"Main Mumbai police cyber crime branch se Inspector Rathore bol raha hoon… aapke naam pe FIR darj ho chuki hai."* | |
| 0:16 | Laptop: dashboard transcript fills in, live, in Hindi + English (Sarvam codemix). Risk meter goes amber. Child's WhatsApp buzzes: **"⚠️ Kavach heads-up: Mummy is on a call with an unknown number that shows warning signs…"** | "Kavach is listening live, in Hinglish. The son gets a heads-up with the exact words." |
| 0:22 | Scammer: *"Aap digital arrest mein hain. Phone mat kaatna aur kisi ko mat bataiye."* Mummy's screen: amber → **red banner "यह कॉल धोखा लग रही है"**. Three beeps in the call. | |
| 0:28 | Scammer: ***"Woh OTP bataiye abhi turant."*** | |
| 0:30 | The call **cuts**. Mummy's phone turns red: **"आपकी सुरक्षा के लिए कॉल काट दी गई"**, and speaks in Hindi: *"यह कॉल धोखा थी, इसलिए काट दी गई। किसी को OTP या पैसे मत दीजिए। Dhanush को आपके बारे में बता दिया गया है।"* Big green button: **"Dhanush को कॉल करें"**. | *(let the Hindi voice play)* |
| 0:35 | Child's WhatsApp: **"🛑 Kavach cut Mummy's call: Asked for an OTP… Call them now."** | "Kavach only cuts when it is near-certain. Here, a 'police officer' asked for an OTP." |

### 0:35 – 1:10 · How it works (one diagram, fast)

Show the architecture slide (Android default dialer → auto-merge → Twilio Media Streams →
Sarvam codemix STT → red-flag rules + Gemini on Vertex AI → WhatsApp + app banner / cut).

> "Android doesn't let any app hear call audio — not even the phone app. So Kavach *is* the phone
> app, and when Mummy answers an unknown number it adds a second line, the Kavach line, and merges
> the call. The audio reaches our server over the phone network. Sarvam transcribes Hindi,
> English and Hinglish live; instant red-flag rules catch OTP, PIN, AnyDesk and 'digital arrest';
> Gemini on Vertex AI reads the whole conversation and explains it in simple Hindi."

Also show: when the merge isn't possible on a phone or carrier, Kavach **fails safe** — it drops
its line, takes Mummy off hold, and keeps protecting with on-phone signals (AnyDesk opened during
the call → cut; banking app opened, a 45-minute call → warn).

### 1:10 – 1:45 · Setup: done once, by the child

Screen-record the setup on Mummy's phone, sped up:
1. Welcome (3 lines, Hindi + English).
2. Names and numbers.
3. **Consent screen** — the phone reads it aloud in Hindi: *"आपके बेटे/बेटी … क्या आप सहमत हैं?"* → **"हाँ, मैं सहमत हूँ"**.
4. Make Kavach the phone app; allow permissions; usage access.
5. Connect → the child gets a WhatsApp welcome with the dashboard link.
6. "Test protection" → dashboard shows **"Test call from Mummy"**.
7. "Mummy is protected." Give the phone back.

> "The parent never has to learn anything. Their phone just works — big buttons, big text, Hindi."

### 1:45 – 2:20 · Responsible AI

Quick cuts with captions:
- **Consent** first, spoken aloud. No consent → no protection.
- **No audio stored.** Audio goes straight to speech-to-text; nothing is recorded.
- **Explains every flag** with the exact words ("OTP bataiye") — never a black-box "scam!".
- **Cuts only when near-certain**: an OTP/PIN/remote-app request, AI ≥ 85%, or AnyDesk open on screen. Otherwise it warns.
- **Saved contacts are never touched.** Outgoing and emergency calls are never touched.
- **Fails safe**: a failed merge never leaves Mummy on hold.
- Show the genuine **clinic reminder** sample staying green.

### 2:20 – 2:45 · Close

> "Built for India — digital arrest, OTP, KYC and AnyDesk scams — and it works for any family
> with an Android phone. Kavach: set up once by the children, protecting the parents every day."

End card: **Kavach — an AI phone app that protects parents from scam calls, set up once by their children.**

---

**Recording notes**
- Twilio trial accounts play a notice when the Kavach line answers; upgrade the account or cut it in editing.
- The child must have messaged the Twilio WhatsApp sandbox in the last 24 h (send "hi"), or the alerts won't be delivered.
- If the live merge fails on the demo phone, record the signals-only path instead (open AnyDesk during the call → cut), and use `npm run simulate:full` for the audio path.
