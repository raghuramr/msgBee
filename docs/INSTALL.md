# Installing msgBee

Two parts can be installed separately:

- The **Android app** — reads and sends your SMS, downloads MMS, drives the web link.
- The **web app** — runs in a browser on your desktop, laptop or iPhone, linked end-to-end
  encrypted to your Android phone over your own server.

They don't need to be set up in order; linking happens later. Pick what you want to install first.

---

## Android

### Option A. Install the debug APK from GitHub (no store)

1. On your computer, open the latest green CI run: <https://github.com/raghuramr/msgBee/actions>.
   Pick the most recent one on `claude/sweet-sagan-pdhrz7` with a green check.
2. Scroll to **Artifacts** at the bottom and download **msgBee-debug-apk** (a zip).
3. Unzip it — inside is `app-debug.apk`.
4. Copy the APK to your phone. Any way works: USB (`adb install app-debug.apk`), email it to
   yourself, drop it in Google Drive, AirDrop from a Mac, etc.
5. On the phone, tap the APK. Android will warn that "this app was built by an unknown developer"
   — tap **Install anyway**.

### Option B. Sideload with ADB (recommended for SMS apps)

Android blocks the SMS permissions for apps installed outside the Play Store in some newer builds
("restricted settings"). An ADB install skips that check and is simpler:

```bash
# On your computer, enable USB debugging on the phone first:
# Settings → About phone → tap "Build number" 7 times, then
# Settings → System → Developer options → USB debugging.
adb install -r ~/Downloads/app-debug.apk
```

### After installing

1. Open msgBee. It will ask you to make it the default SMS app — tap **Yes**. (Android enforces
   this step before granting SMS permissions.)
2. Grant SMS, Contacts, and Notification permissions when asked.
3. If the SMS role dialog is greyed out or the permissions won't stick:
   - Settings → Apps → msgBee → ⋮ (top right) → **Allow restricted settings**, then try again.
4. In India, Play Protect may block installing SMS apps that came from a browser download.
   The fix: Settings → Google → All services → Play Protect → ⚙ → turn **Scan apps with Play Protect**
   off for the install, then back on afterwards. Or use Option B (ADB).
5. **Dual-SIM** — if your phone has two SIMs, open **Web** tab → scroll to *SIM for new messages*
   → pick one, or leave on "Ask each time". The composer shows a chooser on every send.
6. **MMS** — picture messages download automatically once the role is set. If they don't appear,
   check that your APN includes an MMSC entry (Settings → Network → Mobile network → Access Point
   Names → your APN → fields `MMSC`, `MMS proxy`, `MMS port`). Carriers usually set these for you.
7. **Backup** — Web tab → *Backup & restore* → *Save a backup* → pick any location (your phone's
   Files app, Google Drive, OneDrive, Dropbox, SD card, etc.) → set a password. Write that password
   down somewhere safe: without it, the file is unreadable.

### Later: publish to the Google Play Store

- Create a keystore (`keytool -genkey -v -keystore msgbee.jks -alias msgbee -keyalg RSA -keysize 2048 -validity 10000`).
- Put its details in `keystore.properties` at the repo root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).
- Build a signed bundle: `./gradlew :app:bundleRelease`. Never commit the keystore or password.
- At Play Console, declare the SMS permissions, link a privacy policy, fill the Data safety form,
  and declare the foreground service (remote messaging) use.
- New personal developer accounts must complete a closed test with 12 testers for 14 days before
  the first production release.

---

## iPhone and iPad

Apple does **not let third-party apps read or send SMS** outside the EU. This is a platform rule
msgBee can't work around, so there is no native iOS SMS app. Instead, iPhones use the **web app**
linked to your Android.

### The web app on iPhone (works like a native app)

1. On your Android, finish the install above and set up the server (see below).
2. On your iPhone, open **Safari** and go to your `https://sms.yourdomain.com`.
3. Tap the **Share** button → **Add to Home Screen** → **Add**. The msgBee bee appears on your
   Home Screen like any other app and runs full-screen, offline-capable.
4. Open it. On the pair screen, open msgBee on your Android → Web tab → *Scan QR*, then point the
   phone at the iPhone. Confirm the six-digit safety number matches.

### A native iOS message filter (planned, not built)

Apple does let third-party apps **filter** unknown-sender SMS through a Message Filter Extension
(iOS 18+). msgBee could ship this later to sort junk into Messages' built-in categories, but it
can't read your inbox, send, or do most of what msgBee does on Android. It isn't built yet.

---

## The msgBee server (for the web link)

Needed only if you want the web app. The Android app works on its own.

Any small Linux server with Docker and a domain name you point at it works:

```bash
DOMAIN=sms.yourdomain.com docker compose -f deploy/docker-compose.yml up -d --build
```

Caddy fetches HTTPS automatically. Point a DNS A record at the server's IP first.

---

## Desktop (Mac, Windows, Linux)

1. On your phone, finish the install above.
2. On the desktop, open your `https://sms.yourdomain.com` in Chrome, Edge or Brave.
3. Click the **Install app** button in the address bar (⋮ → Install msgBee). The web app becomes
   a standalone app window with its own icon in the Dock/Taskbar.
4. Pair the same way: Android → Web tab → *Scan QR*, point at the desktop screen.

Firefox and Safari work too (no install prompt — add a bookmark to the home screen instead).
