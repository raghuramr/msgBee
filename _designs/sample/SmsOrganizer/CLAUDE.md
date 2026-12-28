# SMS Organizer: project notes for Claude Code

## What this is
An Android SMS app (Kotlin + Jetpack Compose, minSdk 26, sideloaded, Indian bank/telecom sender formats) that organizes messages like Microsoft SMS Organizer, plus a self-hosted web gateway so SMS can be sent/received from a website on the owner's domain.

- `app/`: Android app. Logic in `app/src/main/java/com/smsorganizer/`:
  - `logic/` pure Kotlin: `Classifier`, `Extractor` (OTP, amounts, bill/travel cards), `SpamFilter`. Unit tests in `app/src/test/.../LogicTest.kt`.
  - `data/` Room DB + `SmsRepository` (system SMS provider sync, send/receive, block rules, reminders).
  - `sms/` receivers (default-SMS-app components), notifications.
  - `relay/` web gateway client: `RelayService` (foreground WebSocket), `RelayBus`, `SmsStatusReceiver` (sent/delivered), `RelaySettings`, `RelayScreen`.
  - `ui/` Compose screens.
- `server/`: Node.js (express + ws) relay. Web page with Send/Inbox/threads, login, rate limits, SSE live updates, state persisted to `DATA_DIR/state.json`. `npm test` runs an end-to-end test with a fake phone (all passing).

## Status / caveats
- The Android code has NOT been compiled or run (the authoring workspace had no Android SDK). Expect to fix compile errors on first Gradle sync, then test on a real phone (SMS doesn't work on most emulators).
- Classifier tests are written but have not been run (Kotlin build downloads were blocked).
- MMS is a stub. Incoming messages are forwarded to the web inbox only if the user opts in (default off; "Personal only" recommended).

## Next improvements planned (from comparing SMS Organizer, Clear SMS, Inboxwise)
1. Finance dashboard: parse debit/credit from bank SMS, monthly spend by category, accounts/cards, subscriptions, biggest payments.
2. Scam explanations: say why a message is flagged (look-alike link, OTP request, urgent threat, prize).
3. More cards: package deliveries, flight/train trips, insurance/autopay due dates in one Alerts view.
4. Messaging: scheduled send, drafts, pinned conversations, 30-day recycle bin with undo, dual-SIM, archive.
5. OTP: large copyable notification, optional auto-copy / auto-delete.
6. Search: category and time filters; tappable links.
7. Local backup/restore, dark/light/system theme, MMS.

## Conventions
- Keep `logic/` free of Android dependencies so it stays unit-testable (`./gradlew test`).
- Everything on-device by default; nothing leaves the phone unless the user enables web forwarding.
