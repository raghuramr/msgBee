# msgBee — Product Requirements

Version 0.2, December 2026. Owner: Raghuram R.

## 1. Purpose and scope

msgBee is a private, on‑device SMS app for Android with an optional, end‑to‑end encrypted web
companion the user hosts on their own domain. It replaces Microsoft SMS Organizer (retiring 17 Jan
2027) and matches the "sorted inbox + money passbook" experience LogicInbox popularised, while
adding a desktop browser and iPhone extension via the web link.

In scope for v1:

- Android SMS app with on‑device categorisation
- End‑to‑end encrypted web link to the Android app, served from the user's own domain
- Encrypted backup and restore, user‑owned storage
- Dual‑SIM send with per‑message picker and a saved default
- Receiving and sending **MMS**, including **group MMS**
- Clear detection and messaging around **RCS** (see §7)

Out of scope for v1:

- Being an RCS client (Android platform limits, see §7)
- Native iOS app that reads or sends SMS (Apple platform limits, see §7)
- Backup of message content (lives in Android's SMS database, covered by Android's own cloud backup)
- Business features: broadcast, templates, auto‑responders

## 2. Users

**Primary**: a private individual in India running Android, who gets ~30–200 messages a day across
OTPs, bank transactions, orders, bills, promotions, and a few human conversations. Wants the inbox
sorted without a cloud reading their messages.

**Secondary**: the same user on their laptop or iPhone, wanting to read and reply without picking
the phone up.

**Not targeted**: enterprise, brand accounts, bulk SMS senders. msgBee refuses to send to short
codes or from the browser, and limits web sends to 30/hour and 200/day.

## 3. Platforms

| Platform | Role | How |
| --- | --- | --- |
| Android 8+ | Primary app, SMS gateway | Native APK, min SDK 26, target SDK 36. Kotlin + Jetpack Compose M3. |
| iPhone / iPad | Read and reply | Installable PWA on Safari (Add to Home Screen). No native app — Apple blocks third‑party SMS outside the EU. |
| Desktop (Mac/Win/Linux) | Read and reply | Installable PWA on Chrome, Edge, Brave. Works in Firefox and Safari as a browser tab. |
| Server | Encrypted relay | Node + `ws`, served behind Caddy (HTTPS), on the user's own domain. |

## 4. Functional requirements

### 4.1 Message intake and storage

- R‑INTAKE‑1: msgBee reads the system SMS database (`Telephony.Sms.CONTENT_URI`) and keeps
  messages **on the phone**. No message content leaves the device unless the user links a browser.
- R‑INTAKE‑2: When set as default SMS app, msgBee stores incoming SMS, MMS and the user's own
  outgoing messages in the system database so other apps keep seeing them too.
- R‑INTAKE‑3: Group MMS (multiple recipients) is parsed into a single conversation thread,
  identified by the sorted tuple of participant numbers.

### 4.2 On‑device categorisation

- R‑CAT‑1: Each message is classified into one of: Personal, Money, OTP, Orders & travel, Updates,
  Promotions, Spam. Rules run locally; no cloud lookup.
- R‑CAT‑2: The user can override the category of a sender; the rule persists to Prefs and takes
  precedence on later messages.
- R‑CAT‑3: Known Indian bank, retailer and courier senders produce rich cards (balance change,
  bill due, train/flight PNR, order tracking).

### 4.3 OTPs

- R‑OTP‑1: One‑time codes are extracted on‑device and offered as a one‑tap **Copy** notification
  action, marked sensitive (hidden from clipboard previews on Android 13+).
- R‑OTP‑2: By default OTPs are hidden from the linked browser ("Verification code hidden. Read it
  on your phone."). The user can opt in per session.

### 4.4 Composing and sending

- R‑SEND‑1: SMS send goes through an on‑device outbox so delivery reports flow back to the UI.
- R‑SEND‑2: Scheduled send up to a year ahead, exact alarms when the permission is granted,
  inexact fallback otherwise.
- R‑SEND‑3: On a dual‑SIM phone, the composer either uses the saved default SIM or prompts, per
  the "SIM for new messages" setting.
- R‑SEND‑4: MMS send with one image attachment; recipient list accepts 1..20 numbers (group MMS).
- R‑SEND‑5: Web‑originated sends are rate‑limited to 30/hour and 200/day, cannot address short
  codes, and are approved only once the phone is linked and unlocked.

### 4.5 MMS

- R‑MMS‑1: When set as default SMS app, msgBee receives WAP push notifications, downloads the
  content via `SmsManager.downloadMultimediaMessage`, parses the PDU and shows text + first image
  inline in the chat.
- R‑MMS‑2: Group MMS inbound: all `To`/`Cc` addresses are stored; the thread is the full group,
  not just the sender.
- R‑MMS‑3: A download that fails for carrier reasons produces a notification the user can tap to
  retry; it is not silently dropped.

### 4.6 RCS

- R‑RCS‑1: msgBee **does not send or receive RCS** on Android. The platform does not expose RCS
  to third‑party apps; only Google Messages and carrier RCS clients participate.
- R‑RCS‑2: msgBee **detects** whether Google Messages (or another RCS‑capable client) is
  installed and if the user has RCS enabled there. When relevant it offers one tap to open the
  conversation in that app, for anyone who needs RCS features (reactions, high‑quality media,
  typing indicators).
- R‑RCS‑3: The Settings screen states this limitation plainly; the product does not pretend to
  support RCS.

### 4.7 Web link

- R‑WEB‑1: Linking uses a 16‑character Crockford‑base32 key (80 random bits) shown as a QR code
  or typed, rotated every two minutes, never sent to the relay.
- R‑WEB‑2: Phone and browser perform P‑256 ECDH, derive per‑direction AES‑256‑GCM keys, and show
  the same six‑digit safety number. The phone asks for the screen lock before approval.
- R‑WEB‑3: Replay is prevented by a per‑direction counter in the authenticated data.
- R‑WEB‑4: The user can share everything except spam, personal messages only, or only send.
  OTPs are hidden by default.
- R‑WEB‑5: Browser keys are non‑extractable `CryptoKey` in IndexedDB. Messages stay in memory
  only. Idle sessions unlink after 14 days.
- R‑WEB‑6: The relay sees ciphertext only. It enforces per‑IP connection and frame limits.
- R‑WEB‑7: Web interface supports schedule, cancel, mark‑read, unlink, new conversation and quick
  reply from any thread.

### 4.8 Encrypted backup

- R‑BK‑1: Settings, blocked numbers, sender rules, web‑link policy, SIM default and outbox pack
  into one JSON document, sealed with AES‑256‑GCM using a key derived from the user's password
  via PBKDF2‑HMAC‑SHA256 at 600 000 iterations (OWASP 2023 guideline).
- R‑BK‑2: Save and restore use Android's **SAF document picker**, so any provider the phone
  exposes works: on‑device Files, SD card, Google Drive, OneDrive, Dropbox, Mega, etc.
- R‑BK‑3: Restore shows a summary of what will change and asks to confirm.
- R‑BK‑4: Message contents are NOT in the backup; they remain in the Android SMS database (and
  Android's own cloud backup, when the user has it on).

### 4.9 Privacy and visibility

- R‑PRIV‑1: Spam is never shared with the browser.
- R‑PRIV‑2: While linked, Android shows a permanent foreground‑service notification.
- R‑PRIV‑3: On‑device link keys are wrapped with the Android Keystore.
- R‑PRIV‑4: `android:allowBackup="false"` — automatic Google backup never exports msgBee's
  private key material.

## 5. Non‑functional requirements

### 5.1 Performance

- N‑PERF‑1: Time from WAP push arrival to picture shown in the chat: ≤ 10 s on a working carrier.
- N‑PERF‑2: Time from send tap to SMS submission: ≤ 500 ms.
- N‑PERF‑3: Inbox list scrolls at 60 fps on a mid‑range phone (Snapdragon 7‑series or equivalent).
- N‑PERF‑4: Web pair → first message visible: ≤ 3 s on a local network.

### 5.2 Battery

- N‑BAT‑1: The link's foreground service is only on while the user has an active browser
  linked and one is actually connected; it exits otherwise.
- N‑BAT‑2: Scheduled messages use a single inexact alarm by default; exact alarms only when the
  user has granted the "schedule exact alarm" permission.

### 5.3 Reliability

- N‑REL‑1: Losing the server mid‑conversation: browser reconnects with exponential backoff and
  resumes from the last frame counter it holds; no replay, no out‑of‑order delivery.
- N‑REL‑2: SMS delivery reports (accepted → sent → delivered → failed) update the outbox and
  propagate to the web.

### 5.4 Security (summary — full details in `SECURITY.md`)

- N‑SEC‑1: End‑to‑end encryption on the web link (phone and browser hold the keys; relay does not).
- N‑SEC‑2: Safety number confirmation on pairing.
- N‑SEC‑3: No telemetry, no third‑party requests from the web app, no analytics.
- N‑SEC‑4: Strict Content Security Policy on the served HTML; links in received messages are not
  clickable by default.
- N‑SEC‑5: Not independently security‑reviewed yet; release notes must say so until one happens.

### 5.5 Accessibility

- N‑A11Y‑1: All interactive targets ≥ 48 dp.
- N‑A11Y‑2: Text scales with system font size.
- N‑A11Y‑3: Bubble colours meet WCAG AA contrast in both light and dark themes.

### 5.6 Internationalisation

- N‑I18N‑1: v1 ships English only. The rule engine is tuned for Indian senders (DLT suffixes,
  rupee formatting). Other locales work but may categorise less precisely.

## 6. Architecture

```
┌──────────────┐           encrypted TCP (wss)             ┌──────────────┐
│  Android     │◀──── E2E AES-GCM frames, counter-replayed ──▶│  Browser    │
│  (default    │                                           │  (your laptop│
│  SMS app)    │          dumb relay (your domain)         │   / iPhone)  │
│              │────────┬───── relay only ──────▶─────────▶│              │
│  on-device   │        │   forwards ciphertext            │  no framework│
│  engine      │   ┌────▼──────┐                           │  no 3rd-party│
│              │   │  Node ws  │                           │  requests    │
└──────────────┘   │   + Caddy │                           └──────────────┘
                   └───────────┘
```

Modules:

- `core/` — pure Kotlin. Message engine (categorisation, OTP, scam, bank/money/bills/orders),
  outbox state, link crypto, MMS PDU parser, backup packaging. Zero Android dependencies, so iOS
  via KMP is a later option.
- `app/` — Android app, Compose UI. Owns the system SMS role.
- `relay/` — Node `ws` server, serves `web/` and forwards opaque frames.
- `web/` — framework‑free PWA.
- `deploy/` — Docker + Caddy to self‑host.
- `e2e/` — Playwright + jsQR end‑to‑end test.

## 7. Platform constraints (what msgBee can't do, and why)

| Constraint | What it means | Workaround |
| --- | --- | --- |
| **RCS on Android** | Google does not expose the RCS stack (Jibe/Universal Profile) to third‑party apps. Only Google Messages and some carrier apps send/receive RCS. | msgBee detects whether an RCS‑capable app is the system messenger and offers to open the thread there. |
| **iOS third‑party SMS** | Apple blocks third‑party apps from reading or sending SMS outside the EU. The TelephonyMessagingKit API is EU‑only. | iPhone uses the web app linked to the user's Android. |
| **MMS on iOS** | Same as above. | Same. |
| **Google Play Protect in India** | May block installing SMS apps that came from a browser download. | ADB install, or Play Store once published. |
| **Android 13+ restricted settings** | Sideloaded apps can't be granted SMS role until the user flips "Allow restricted settings". | One‑off in Settings → Apps → msgBee → ⋮. |

## 8. Dependencies

Runtime:

- Kotlin stdlib + kotlinx.serialization (MIT / Apache 2.0)
- Compose BOM 2025.10 (Apache 2.0)
- OkHttp 4.12 (Apache 2.0)
- ZXing Android Embedded 4.3 (Apache 2.0)
- Node 22, `ws` 8 (MIT), Caddy 2 (Apache 2.0)

No telemetry library, no analytics, no crash reporter, no ad SDK.

## 9. Success metrics (for us, not sent anywhere)

- User reports (in issues or in the backlog): inbox sorting accuracy (target ≥ 95 % on a labelled
  sample of 500 Indian SMS)
- OTP extraction accuracy (target ≥ 99 % on a labelled sample of 200 bank/retail OTPs)
- Zero false positives on scam flagging (we'd rather miss a scam than flag a legitimate bank
  message as one)
- Web link pair rate (anecdotal — users successfully linking first try without reading the docs)

## 10. Open questions

1. Does Microsoft's SMS Organizer data file export (if they offer one at retirement) parse enough
   to seed msgBee's blocked‑sender and category rules? To check in January 2027.
2. Will Play Protect's "block SMS apps from the browser" extend beyond India by late 2027?
3. Should we build an iOS Message Filter Extension (junk filtering inside Apple Messages) as a
   small companion target? Low priority, high platform cost.
