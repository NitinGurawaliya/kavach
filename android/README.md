# Kavach Android app

Kotlin + Jetpack Compose, package `app.kavach.guard`, minSdk 29, target/compile SDK 37 (37.2).
AGP 9.5.3 (built-in Kotlin), Gradle 9.9.4 wrapper, Kotlin 2.4.21.

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties
echo "kavach.serverUrl=https://your-server.example.com" >> local.properties   # optional, editable in setup
./gradlew assembleDebug testDebugUnitTest
# -> app/build/outputs/apk/debug/app-debug.apk
```

Needs the SDK packages `platforms;android-37.2` and `build-tools;37.0.0` (or newer).

| Path | What |
|---|---|
| `core/` | Pure Kotlin, unit-tested: E.164 + "is unknown" rule, merge state machine (fail-safe), server messages, app package lists |
| `telecom/KavachInCallService.kt` | Default-dialer InCallService: tracks calls, decides which to protect |
| `telecom/ProtectionController.kt` | One protected call: server start/end, auto-merge, signals, live link, risk banner, cut |
| `telecom/TelecomCallHandle.kt` | Wraps `android.telecom.Call` for the state machine |
| `telecom/Notifications.kt`, `CallService.kt` | Incoming full-screen notification + ringtone, `phoneCall` foreground service |
| `signals/SignalSampler.kt` | Foreground app (UsageStatsManager), remote apps installed during the call, call length |
| `net/` | HTTPS JSON API, OkHttp WebSocket live link with backoff |
| `ui/` | Setup flow (consent with Hindi TTS), home (keypad, contacts), in-call, cut screen, settings (PIN), debug log, merge test |

Hidden settings: long-press the green shield bar on the home screen, enter the 4-digit PIN.
There: **Merge test**, **Debug log**, auto-merge switch, family dashboard link, run setup again.
