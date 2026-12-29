# msgBee

A private SMS app for Android that sorts your texts on the phone, with a web app (installable on
desktop) linked to it end to end encrypted.

| Folder | What it is |
| --- | --- |
| `core/` | Message understanding (categories, OTP, bank, bills, travel, orders, scam) and the phone side of the web link. Pure Kotlin. |
| `app/` | The Android app (Kotlin, Jetpack Compose). |
| `web/` | The web app. No framework and no third-party requests. |
| `relay/` | Small Node server that serves `web/` and passes encrypted frames. |
| `deploy/` | Docker + Caddy, to host the relay on your own domain with HTTPS. |
| `e2e/` | Browser test: real relay, real link code, invented inbox. |

See [docs/SECURITY.md](docs/SECURITY.md) and [docs/INSTALL.md](docs/INSTALL.md).

## Develop

```bash
./gradlew :core:test
```

```bash
cd relay && npm ci && npm test && npm start
```

Try the web app without a phone: start the relay, then run the demo phone and type `newkey`.

```bash
CP="$(./gradlew -q :core:printSimulatorClasspath | tail -1)"
java -cp "$CP" com.msgbee.core.PhoneSimulatorKt ws://localhost:8787/link
```

The Android app is included in the build when `ANDROID_HOME` is set (or `local.properties` exists):

```bash
./gradlew :app:assembleDebug
```

## Status

Not done yet: MMS and group messages, RCS, dual-SIM selection, budgets, encrypted backup, home
screen widget, and iOS. The icon is a placeholder until the real logo is added.
