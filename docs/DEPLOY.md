# Deploying the msgBee web + relay

msgBee ships two deployable pieces, which don't have to live together:

1. **web/** — a static site (HTML, CSS, vanilla JS, a Service Worker). Zero server logic.
2. **relay/** — a tiny Node WebSocket server that forwards opaque frames between the phone and the
   browser. Reads nothing it forwards; keeps nothing on disk.

Three deploy shapes are supported:

| Shape | Web is served by | Relay is served by | When to use |
| --- | --- | --- | --- |
| A. Vercel + external relay | **Vercel** | **Fly.io / Railway / your VPS** | You already use Vercel; you want a global CDN for the web app and a small, long-lived socket server elsewhere. |
| B. Self-hosted, one box | Your relay (also serves /web) | Same relay | One domain, one Docker compose. Simplest. |
| C. Static web + co-located relay | Nginx / Caddy | Separate Node service | You already run Nginx and want to stick with it. |

The rest of this file is the step-by-step for each.

---

## Shape A — Vercel for web + Fly.io for relay

### Web on Vercel

The repo already has `vercel.json` at the root. It tells Vercel:

- No build step; serve `web/` as the site root.
- Strict security headers (CSP, HSTS, X-Frame-Options, Referrer-Policy, Permissions-Policy).
- Service worker gets `Cache-Control: must-revalidate` so new versions reach users on the next
  visit without a hard refresh.

To deploy:

```bash
# One-time
npm install -g vercel
vercel link            # link the repo to a project; pick scope and project name
# Each deploy
vercel --prod
```

Or push the repo to a GitHub project Vercel watches, and Vercel deploys on every push automatically.

Your domain: in the Vercel dashboard, Project → Settings → Domains → add `sms.yourdomain.com`
and point its DNS CNAME to `cname.vercel-dns.com`. Vercel provisions HTTPS automatically.

### Point the web at your relay

By default `web/` connects to the WebSocket at the same origin (`wss://<your-vercel-host>/link`),
which doesn't exist on Vercel. Edit `web/index.html` and set the relay URL in the config block:

```html
<script id="msgbee-config" type="application/json">{"relay":"wss://msgbee-relay.fly.dev/link"}</script>
```

Commit and push; the next Vercel deploy picks it up.

### Relay on Fly.io

The relay is a tiny Node server. Any host that runs long‑lived processes works; Fly.io is a good
default (small free‑tier app, global anycast, free TLS).

A minimal `fly.toml` plus `Dockerfile.relay`:

```toml
# fly.toml  — place at repo root
app = "msgbee-relay"
primary_region = "sin"      # pick the region closest to you

[build]
  dockerfile = "deploy/Dockerfile.relay"

[env]
  PORT = "8787"
  TRUST_PROXY = "1"
  ALLOWED_ORIGINS = "https://sms.yourdomain.com"   # your Vercel domain

[http_service]
  internal_port = 8787
  force_https = true
  auto_stop_machines = false        # WebSocket relays must stay up
  auto_start_machines = true
  min_machines_running = 1
```

```dockerfile
# deploy/Dockerfile.relay
FROM node:22-alpine
WORKDIR /app
COPY relay/package.json relay/package-lock.json relay/
RUN cd relay && npm ci --omit=dev
COPY relay/server.mjs relay/
# No web/ — Vercel serves that.
USER node
EXPOSE 8787
CMD ["node", "relay/server.mjs"]
```

Then:

```bash
curl -L https://fly.io/install.sh | sh
fly launch --no-deploy        # creates the app if it doesn't exist
fly deploy
fly certs add sms-relay.yourdomain.com   # optional custom subdomain for the relay
```

**Why `ALLOWED_ORIGINS` matters.** The relay refuses WebSocket upgrades whose `Origin` isn't
same-origin or on this list. Without this env var, your Vercel-hosted web app can't open the
socket. Put the exact origin (`https://sms.yourdomain.com`); add Vercel preview URLs with
wildcards if you want them to work too — the relay accepts a comma-separated list of origins
and bare hostnames.

### On the Android phone

- Open msgBee → **Web** tab.
- Enter the Vercel domain: `sms.yourdomain.com`.
- Tap **Scan QR** and point at the Vercel-hosted page.

The pairing crypto doesn't change: phone and browser derive keys from the 16-character code the
phone shows. The relay sees only ciphertext.

---

## Shape B — Self-hosted (one Docker compose)

The original one-box deploy still works and is simpler.

```bash
DOMAIN=sms.yourdomain.com docker compose -f deploy/docker-compose.yml up -d --build
```

Caddy terminates TLS, proxies `/link` to the relay and serves `web/` as static.
In this shape, leave the `<script id="msgbee-config">{"relay":""}</script>` empty — the web
falls back to same-origin.

---

## Shape C — Static web + separate relay with your own nginx

You already run nginx. Point one `server { listen 443 ssl; server_name sms.yourdomain.com; }` at
the `web/` directory. Run the relay as a systemd service on a port only nginx can reach, and
upstream `location /link` to it. The nginx config needs the WebSocket upgrade headers:

```nginx
location /link {
    proxy_pass http://127.0.0.1:8787;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_read_timeout 1h;
}
```

Leave the web config block empty (same-origin) in this shape.

---

## A few things to know

- The web app and the relay share a repo and a Service Worker version. Bump `web/sw.js`'s cache
  name (`msgbee-vN`) on every substantive change or already‑linked browsers will cache an old
  copy for a visit after each deploy.
- The relay keeps nothing on disk. Restarts drop queued offline frames — that's fine; both sides
  resend on reconnect.
- For Fly.io's `auto_stop_machines`, make sure it's **false**. WebSocket relays with idle‑stop
  enabled will churn connections and look broken.
- Vercel's logs don't see WebSocket frames (there aren't any — the socket lives elsewhere). The
  `/link` 404 you see if misconfigured is Vercel saying "I don't serve that path"; check the
  config block in index.html.
- On a dual‑host setup, the relay's CSP is now irrelevant to the web app; Vercel's CSP header
  governs what the page loads. The repo's `vercel.json` is strict by default.
