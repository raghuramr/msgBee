# Install without a store

## Phone (APK)

1. Get `msgBee-debug-apk` from the latest CI run (GitHub → Actions), or build it.
2. Install it. A USB install (`adb install -r app-debug.apk`) avoids most of the blocks below.
3. If Android refuses the SMS role or permissions ("restricted setting"): Settings → Apps → msgBee →
   ⋮ → **Allow restricted settings**, then try again.
4. In India, Play Protect may block installing SMS apps downloaded through a browser or chat app.
   Use the USB install.
5. Set msgBee as the default SMS app, and set its battery use to **Unrestricted** if you link a browser.

While msgBee is the default SMS app, **picture messages (MMS) are not downloaded**.

## Server (your own domain)

Point a DNS A record such as `sms.yourdomain.com` at a small server with Docker, then:

```bash
DOMAIN=sms.yourdomain.com docker compose -f deploy/docker-compose.yml up -d --build
```

On the phone open **Web**, enter the same host name, then scan the QR code shown at that address.

## Desktop

Open your domain in Chrome or Edge and use **Install app** in the address bar.

## Publishing on Google Play later

- Upload a signed bundle: create a keystore, list it in `keystore.properties` (`storeFile`,
  `storePassword`, `keyAlias`, `keyPassword`), then run `./gradlew :app:bundleRelease`. Never commit
  either file.
- `com.msgbee.app` becomes permanent at the first upload. Change it before then if you want your own.
- Needed: the SMS permissions declaration, a privacy policy page, the Data safety form, and the
  foreground service (remote messaging) declaration. New personal developer accounts must also run a
  closed test with 12 testers for 14 days.
- The web link is the part most likely to draw review questions. Re-check the SMS policy before
  submitting.

## iOS

Apple does not let third-party apps read or send SMS outside the EU, so an iPhone cannot be the
gateway. An iPhone can use the web app linked to an Android phone. A native message *filter*
extension (junk and category sorting inside Apple's Messages) is possible but not built.
