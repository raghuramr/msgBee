# How the web link is protected

- **Linking.** A 16-character key (80 random bits) is shown as a QR code by the browser, or as text by
  the phone. It changes every two minutes. It is never sent to the server.
- **Key agreement.** Both sides exchange P-256 public keys encrypted with a key derived from the link
  key, then derive one AES-256-GCM key per direction. Forging the exchange needs the link key.
- **Confirmation.** Phone and browser show the same six-digit number. The phone asks for your screen
  lock before allowing.
- **Replay.** Every frame carries a counter that is part of the authenticated data.
- **Least exposure.** Spam is never shared. OTP messages are hidden from the browser unless you turn
  that on. You can also share only personal messages, or nothing (send only).
- **Limits on the phone.** Web requests cannot message short codes, and are capped at 30 an hour and
  200 a day, whatever the browser or server says.
- **Visibility.** While linked, Android shows a permanent notification.
- **At rest.** The phone's link keys are encrypted by the Android Keystore. The browser holds
  non-extractable keys, keeps messages only in memory, and unlinks after 14 idle days.

## What this does not protect against

- **Whoever hosts the web page.** The relay cannot read traffic, but it serves the JavaScript. A
  compromised server could serve altered code. Host it yourself and keep it patched.
- **A computer with malware**, or someone using your unlocked browser.
- **Being tricked into scanning** someone else's QR code. Only scan codes on a screen you control.
- **SMS itself** is not encrypted by mobile networks.
- The relay can see IP addresses, timing and message sizes.

This design has not had an independent security review. Get one before offering it to the public.
