# Kavach: AI shield that stops scam calls live

Kavach ("shield" in Hindi) is an Android phone app that protects parents in India from scam calls. It joins calls from
unknown numbers, understands the conversation as it happens, cuts the call when it is a scam, and alerts the family on
WhatsApp.

**[Live demo](https://kavach.hopesalive-1947.workers.dev)** (no login: press a demo call and watch it being judged) ·
**[Android APK](https://github.com/NitinGurawaliya/kavach/raw/apk/kavach-v6.apk)** (prototype)

![What the parent sees: listening, warning, call cut](docs/images/parent.png)

## Why it is different

- **It acts during the call**, not after it. Blocking known spam numbers does not help when the number is new.
- **It judges the conversation, not keywords.** A fake bank asking for an OTP is cut. A delivery agent at the gate asking
  for a delivery OTP is left alone.
- **The AI cannot cut a call on its word alone.** It must quote the caller, code checks the quote was really said, and
  the scam rules or a second AI check must agree.

| Fake bank asks for an OTP: stopped | Real delivery asks for an OTP: left alone |
|---|---|
| ![Scam stopped](docs/images/scam.png) | ![Genuine call](docs/images/genuine.png) |

## How it works

```mermaid
flowchart LR
  A[Unknown number calls] --> B[Android app merges in the Kavach line]
  B --> C[Twilio streams the audio]
  C --> D[Gemini: speech to text]
  D --> E[Scam-phrase rules]
  D --> F[AI judge: Gemini on Vertex AI]
  E --> G{Do they agree?}
  F --> G
  G -->|suspicious| H[Warning on the phone]
  G -->|scam| I[Call cut + WhatsApp alert]
  G -->|genuine| J[Left alone]
```

Android does not let apps hear call audio, so Kavach is the phone app and merges a phone line into the call as a silent
third person. Calls from saved contacts are never listened to.

## Where to look in the code

| What | File |
|---|---|
| When a call may be cut | [`server/src/analyzer/autocut.js`](server/src/analyzer/autocut.js) |
| What the AI is told, and the check for invented quotes | [`server/src/analyzer/llm.js`](server/src/analyzer/llm.js) |
| Combining the rules and the AI during a call | [`server/src/analyzer/session.js`](server/src/analyzer/session.js) |
| Indian scam phrases (Hindi, Hinglish, English) | [`server/src/analyzer/rules.js`](server/src/analyzer/rules.js) |
| Live call audio from Twilio | [`server/src/twilio-media.js`](server/src/twilio-media.js) |
| Merging the Kavach line into a call | [`MergeStateMachine.kt`](android/app/src/main/java/app/kavach/guard/core/MergeStateMachine.kt) |
| Protecting a call on the phone | [`ProtectionController.kt`](android/app/src/main/java/app/kavach/guard/telecom/ProtectionController.kt) |
| Web dashboard | [`dashboard/src/`](dashboard/src) |
| Cloudflare version of the server | [`server/src/cloudflare/worker.js`](server/src/cloudflare/worker.js) |

Folders: `android/` (Kotlin, Jetpack Compose), `server/` (Node.js, runs on Cloudflare Workers), `dashboard/` (React,
Mantine), `docs/`. More detail: [server](server/README.md), [app](android/README.md),
[design decisions](DECISIONS.md), [status](STATUS.md).

## Run it

Needs Node 20 or newer. No keys are needed for the tests or the demo page; without keys the demo uses the rules only and
alerts are previews.

```bash
cd server
npm install
npm test        # 65 tests
npm start       # then open http://localhost:3000
```

`npm run eval` plays 16 typed calls to the real AI judge (needs a Vertex AI key). To build the app: `cd android` and
`./gradlew assembleDebug`.

## What we tested

| Test | Result |
|---|---|
| Server tests | 65 of 65 pass |
| 16 typed calls judged by the real AI (`server/test/eval/calls.json`) | 8 of 8 scams cut, 8 of 8 genuine calls left alone |
| Real phone: "bank" asks for an OTP | Cut, about 3 seconds after the request was heard |
| Real phone: unclear "Amazon" caller asks for an OTP to "confirm the order" | Warning only |
| Real phone: delivery at the gate asks for a delivery OTP | Left alone |

The 16 calls are a small set we wrote ourselves, and testers played the callers on the real phone. This is not a
real-world accuracy figure.

## Current limits

- Kavach takes about 7 to 12 seconds to join a call, with a short hold.
- It listens to at most 3 minutes of a call.
- Tested on one real phone and network (Jio).
- Live protection works only on our verified test numbers while our Twilio account is on the trial plan.
