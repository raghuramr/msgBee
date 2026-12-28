# SMS relay server

Web page + API on your domain. Your phone keeps an outgoing secure WebSocket to `/device`; when you send from the web page, the server forwards the request to the phone, which sends the SMS from its SIM.

## Deploy (any small VPS with Docker)
1. Point a DNS A record, e.g. `sms.yourdomain.com`, at the server's IP.
2. Edit `Caddyfile` and put your domain in place of `sms.example.com`.
3. `cp .env.example .env` and set strong values (`openssl rand -base64 32`).
4. `docker compose up -d --build`
5. Open `https://sms.yourdomain.com`, sign in.

Without Docker: `npm install`, export the env vars, `node server.js`, and put any HTTPS reverse proxy in front (it must pass WebSocket upgrades).

## Phone
In the app: menu > **Web sending**, enter `https://sms.yourdomain.com` and the `DEVICE_TOKEN`, switch it on, and allow the app to ignore battery optimisation.

**Inbox / replies:** on the same screen choose what to forward (default: nothing). "Personal only" is recommended; OTP and bank messages are only forwarded if you pick "Everything". Replies appear in the web Inbox, and you can answer from there.

**Delivery status** on each sent message: accepted (phone took it) -> sent (left the phone) -> delivered (reached the recipient, if their carrier reports it) or failed (with the reason).

## API (for scripts)
Set `API_KEY` in `.env`, then:

    curl -X POST https://sms.yourdomain.com/api/send \
      -H "Authorization: Bearer $API_KEY" -H "Content-Type: application/json" \
      -d '{"to":"+919876543210","text":"Hello"}'

## Safety built in
- Password login (HttpOnly, SameSite=Strict, Secure cookie), 5 login tries per 15 min per IP
- Separate long token for the phone connection; HTTPS required
- Limits: `SEND_PER_MINUTE` (6) and `SEND_PER_DAY` (200); number and length validation
- Only the phone ever connects out; no inbound ports on the phone
- Inbox and history are saved in the `relay_data` Docker volume (`state.json`, owner-only); delete it to wipe stored messages

## Test
`npm test` starts the server with a fake phone and checks login, sending, limits and offline behaviour.
