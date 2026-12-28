# SMS Organizer (Kotlin + Jetpack Compose)

An offline SMS app that sorts messages like Microsoft SMS Organizer did.

## Features
- **Smart categories** (on-device regex rules): Personal, Transactions, OTP, Promotions, Updates, Spam
- **Cards**: upcoming bills/EMIs (amount + due date) and trips (PNR / flight), with one-tap reminders
- **Spam & blocking**: heuristic spam score, block senders (`HDFCBK` matches `AX-HDFCBK-S`; phone numbers match on last 10 digits) and keywords
- **OTP**: code detected and a "Copy" button in the notification and in the chat
- **Reminders**: auto "pay bill" reminder at 9 AM the day before the due date; manual reminders; re-armed after reboot
- **Search** across all messages, contact names for personal threads
- Receives/sends SMS as the **default SMS app**; if not default it still reads and organizes the inbox

## Build
1. Open this folder in Android Studio (Koala or newer) and let Gradle sync.
2. Run on a phone (SMS does not work on most emulators).
3. On first launch grant the permissions, then tap **Set default** on the home banner.

## Where to tweak the rules
`app/src/main/java/com/smsorganizer/logic/` has `Classifier.kt`, `Extractor.kt`, `SpamFilter.kt`. They have no Android dependencies, and `app/src/test/.../LogicTest.kt` covers them (`./gradlew test`).

## Not done yet
- MMS / group messages (receiver is a stub)
- Delivery reports, SIM selection, dual-SIM
- Backup/restore, dark theme tuning
- Rules are tuned for Indian bank/telecom sender formats; add patterns for other regions

## Web sending (send SMS from your domain)
See `server/README.md`. Deploy the server to your domain, then in the app: menu > **Web sending**.
