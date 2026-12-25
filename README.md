# Kavach

An AI phone app that protects parents from scam calls — set up once by their children.

- `android/` — the Android app (default phone app, auto-merges the Kavach line into calls from unknown numbers, on-phone signals, Hindi warnings, auto-cut). See `android/README.md`.
- `server/` — Node.js backend: Twilio Media Streams, Sarvam live STT, red-flag rules + Gemini on Vertex AI, WhatsApp alerts, family dashboard. See `server/README.md`.
- `docs/DEMO.md` (video script), `docs/DEVPOST.md` (submission draft).
- `dashboard/` — source of the web dashboard (React, Mantine). `npm run build` there writes to `server/public/`.
- `PLAN.md` (the build plan), `DECISIONS.md` (judgement calls + doc links), `STATUS.md` (what works, what's untested, morning checklist).
