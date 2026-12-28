import express from 'express';
import http from 'http';
import crypto from 'crypto';
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';
import { WebSocketServer } from 'ws';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

// ---------------------------------------------------------------- config
const PORT = Number(process.env.PORT || 3000);
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || '';
const DEVICE_TOKEN = process.env.DEVICE_TOKEN || '';
const API_KEY = process.env.API_KEY || ''; // optional, for scripts: Authorization: Bearer <API_KEY>
const SESSION_SECRET = process.env.SESSION_SECRET || crypto.randomBytes(32).toString('hex');
const SEND_PER_MINUTE = Number(process.env.SEND_PER_MINUTE || 6);
const SEND_PER_DAY = Number(process.env.SEND_PER_DAY || 200);
const SEND_TIMEOUT_MS = Number(process.env.SEND_TIMEOUT_MS || 20000);
const COOKIE_SECURE = process.env.COOKIE_SECURE !== 'false'; // set false only for local http testing

if (ADMIN_PASSWORD.length < 8 || DEVICE_TOKEN.length < 16) {
  console.error('Set ADMIN_PASSWORD (>= 8 chars) and DEVICE_TOKEN (>= 16 chars) in the environment.');
  process.exit(1);
}

// ---------------------------------------------------------------- helpers
const safeEqual = (a, b) => {
  const ha = crypto.createHash('sha256').update(String(a)).digest();
  const hb = crypto.createHash('sha256').update(String(b)).digest();
  return crypto.timingSafeEqual(ha, hb);
};

const sign = (v) => crypto.createHmac('sha256', SESSION_SECRET).update(v).digest('base64url');

function makeSession() {
  const payload = String(Date.now() + 7 * 24 * 3600 * 1000);
  return `${payload}.${sign(payload)}`;
}

function validSession(token) {
  if (!token) return false;
  const [payload, mac] = token.split('.');
  if (!payload || !mac) return false;
  if (!safeEqual(sign(payload), mac)) return false;
  return Number(payload) > Date.now();
}

function parseCookies(header = '') {
  const out = {};
  for (const part of header.split(';')) {
    const i = part.indexOf('=');
    if (i > 0) out[part.slice(0, i).trim()] = decodeURIComponent(part.slice(i + 1).trim());
  }
  return out;
}

/** Sliding-window limiter: allow `max` hits per `windowMs` per key. */
function makeLimiter(max, windowMs) {
  const hits = new Map();
  return (key) => {
    const now = Date.now();
    const arr = (hits.get(key) || []).filter((t) => now - t < windowMs);
    if (arr.length >= max) { hits.set(key, arr); return false; }
    arr.push(now);
    hits.set(key, arr);
    return true;
  };
}

const loginLimiter = makeLimiter(5, 15 * 60 * 1000);
const minuteLimiter = makeLimiter(SEND_PER_MINUTE, 60 * 1000);
const dayLimiter = makeLimiter(SEND_PER_DAY, 24 * 3600 * 1000);

const PHONE_RE = /^\+?[0-9]{6,15}$/;
const normalizeNumber = (s) => String(s || '').replace(/[\s\-()]/g, '');

// ---------------------------------------------------------------- state
const DATA_DIR = process.env.DATA_DIR || path.join(__dirname, 'data');
const STATE_FILE = path.join(DATA_DIR, 'state.json');

let device = null; // { ws, name, battery, since, lastSeen }
const pending = new Map(); // id -> { resolve, timer }
let history = []; // sent messages, newest first
let inbox = [];   // received messages, newest first: { key, from, body, ts, read }

try {
  const s = JSON.parse(fs.readFileSync(STATE_FILE, 'utf8'));
  history = Array.isArray(s.history) ? s.history : [];
  inbox = Array.isArray(s.inbox) ? s.inbox : [];
  // Anything still "sending" when the server stopped can no longer be confirmed.
  for (const h of history) if (h.status === 'sending') { h.status = 'failed'; h.error = 'Server restarted'; }
} catch { /* first run */ }

let saveTimer = null;
function saveSoon() {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(() => {
    try {
      fs.mkdirSync(DATA_DIR, { recursive: true });
      const tmp = STATE_FILE + '.tmp';
      fs.writeFileSync(tmp, JSON.stringify({ history, inbox }), { mode: 0o600 });
      fs.renameSync(tmp, STATE_FILE);
    } catch (e) { console.error('could not save state:', e.message); }
  }, 500);
}

// Live updates to open web pages (Server-Sent Events).
const sseClients = new Set();
function broadcast(type) {
  for (const res of sseClients) res.write(`data: ${JSON.stringify({ type })}\n\n`);
}
setInterval(() => { for (const res of sseClients) res.write(': ping\n\n'); }, 25000).unref();

function addHistory(entry) {
  history.unshift(entry);
  if (history.length > 200) history.pop();
  saveSoon(); broadcast('history');
}

// sending -> accepted (phone took it) -> sent (left the phone) -> delivered. "failed" is final.
const RANK = { sending: 0, accepted: 1, sent: 2, delivered: 3 };
function advance(entry, status) {
  if (entry.status === 'failed') return;
  if ((RANK[status] ?? -1) > (RANK[entry.status] ?? -1)) { entry.status = status; saveSoon(); broadcast('history'); }
}
function fail(entry, error) {
  entry.status = 'failed'; entry.error = String(error || 'Failed').slice(0, 200);
  saveSoon(); broadcast('history');
}

function addIncoming(m) {
  const key = String(m?.key ?? '').slice(0, 100);
  const from = String(m?.from ?? '').slice(0, 40);
  const body = String(m?.body ?? '').slice(0, 2000);
  const ts = Number(m?.ts) || Date.now();
  if (!key || !from || !body) return;
  if (inbox.some((x) => x.key === key)) return; // phone may resend after reconnect
  inbox.unshift({ key, from, body, ts, read: false });
  inbox.sort((a, b) => b.ts - a.ts);
  if (inbox.length > 500) inbox.length = 500;
  saveSoon(); broadcast('inbox');
}

// ---------------------------------------------------------------- http
const app = express();
app.set('trust proxy', 1);
app.disable('x-powered-by');
app.use(express.json({ limit: '10kb' }));

app.use((req, res, next) => {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('X-Frame-Options', 'DENY');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('Content-Security-Policy', "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'");
  next();
});

function auth(req, res, next) {
  const cookies = parseCookies(req.headers.cookie);
  if (validSession(cookies.sid)) return next();
  const h = req.headers.authorization || '';
  if (API_KEY && h.startsWith('Bearer ') && safeEqual(h.slice(7), API_KEY)) return next();
  res.status(401).json({ error: 'Not authorized' });
}

// POST bodies must be JSON; with SameSite=Strict this blocks cross-site form posts.
function jsonOnly(req, res, next) {
  if (!req.is('application/json')) return res.status(415).json({ error: 'Use application/json' });
  next();
}

app.post('/api/login', jsonOnly, (req, res) => {
  if (!loginLimiter(req.ip)) return res.status(429).json({ error: 'Too many attempts. Try again later.' });
  if (!safeEqual(req.body?.password ?? '', ADMIN_PASSWORD)) return res.status(401).json({ error: 'Wrong password' });
  const flags = ['HttpOnly', 'SameSite=Strict', 'Path=/', `Max-Age=${7 * 24 * 3600}`];
  if (COOKIE_SECURE) flags.push('Secure');
  res.setHeader('Set-Cookie', `sid=${makeSession()}; ${flags.join('; ')}`);
  res.json({ ok: true });
});

app.post('/api/logout', jsonOnly, (req, res) => {
  res.setHeader('Set-Cookie', 'sid=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0');
  res.json({ ok: true });
});

app.get('/api/status', auth, (req, res) => {
  res.json({
    online: !!device,
    name: device?.name ?? null,
    battery: device?.battery ?? null,
    lastSeen: device?.lastSeen ?? null,
    limits: { perMinute: SEND_PER_MINUTE, perDay: SEND_PER_DAY },
    unread: inbox.filter((m) => !m.read).length,
    history: history.slice(0, 100)
  });
});

app.get('/api/inbox', auth, (req, res) => {
  res.json({ messages: inbox, unread: inbox.filter((m) => !m.read).length });
});

app.post('/api/inbox/read', auth, jsonOnly, (req, res) => {
  const from = req.body?.from;
  for (const m of inbox) if (req.body?.all === true || m.from === from) m.read = true;
  saveSoon(); broadcast('inbox');
  res.json({ ok: true });
});

app.get('/api/events', auth, (req, res) => {
  res.set({
    'Content-Type': 'text/event-stream',
    'Cache-Control': 'no-cache, no-transform',
    Connection: 'keep-alive',
    'X-Accel-Buffering': 'no'
  });
  res.flushHeaders();
  res.write('retry: 3000\n\n');
  sseClients.add(res);
  req.on('close', () => sseClients.delete(res));
});

app.post('/api/send', auth, jsonOnly, async (req, res) => {
  const to = normalizeNumber(req.body?.to);
  const text = String(req.body?.text ?? '');

  if (!PHONE_RE.test(to)) return res.status(400).json({ error: 'Invalid phone number' });
  if (!text.trim() || text.length > 1000) return res.status(400).json({ error: 'Message must be 1-1000 characters' });
  if (!device) return res.status(503).json({ error: 'Phone is offline' });
  if (!minuteLimiter('global')) return res.status(429).json({ error: 'Too many messages per minute' });
  if (!dayLimiter('global')) return res.status(429).json({ error: 'Daily limit reached' });

  const id = crypto.randomUUID();
  const entry = { id, to, text, at: Date.now(), status: 'sending', error: null };
  addHistory(entry);

  const result = await new Promise((resolve) => {
    const timer = setTimeout(() => { pending.delete(id); resolve({ ok: false, error: 'Phone did not respond in time' }); }, SEND_TIMEOUT_MS);
    pending.set(id, { resolve, timer });
    try {
      device.ws.send(JSON.stringify({ type: 'send', id, to, text }));
    } catch (e) {
      clearTimeout(timer); pending.delete(id);
      resolve({ ok: false, error: 'Could not reach phone' });
    }
  });

  if (!result.ok) {
    fail(entry, result.error || 'Unknown error');
    return res.status(502).json({ error: entry.error, id });
  }
  advance(entry, 'accepted'); // later "sent" / "delivered" reports arrive from the phone
  res.json({ ok: true, id });
});

app.use(express.static(path.join(__dirname, 'public'), { index: 'index.html' }));

// ---------------------------------------------------------------- websocket (phone)
const server = http.createServer(app);
const wss = new WebSocketServer({ noServer: true, maxPayload: 16 * 1024 });

server.on('upgrade', (req, socket, head) => {
  const url = new URL(req.url, 'http://x');
  if (url.pathname !== '/device') return socket.destroy();
  const h = req.headers.authorization || '';
  const token = h.startsWith('Bearer ') ? h.slice(7) : '';
  if (!safeEqual(token, DEVICE_TOKEN)) {
    socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n');
    return socket.destroy();
  }
  wss.handleUpgrade(req, socket, head, (ws) => wss.emit('connection', ws, req));
});

wss.on('connection', (ws) => {
  if (device) { try { device.ws.close(4000, 'replaced'); } catch {} }
  const me = { ws, name: 'Phone', battery: null, since: Date.now(), lastSeen: Date.now() };
  device = me;
  broadcast('status');
  ws.isAlive = true;
  console.log('phone connected');

  ws.on('pong', () => { ws.isAlive = true; me.lastSeen = Date.now(); });
  ws.on('message', (raw) => {
    me.lastSeen = Date.now();
    let m;
    try { m = JSON.parse(raw.toString()); } catch { return; }
    if (m.type === 'hello') {
      me.name = String(m.name || 'Phone').slice(0, 60);
      me.battery = Number.isFinite(m.battery) ? m.battery : null;
      broadcast('status');
    } else if (m.type === 'result' && pending.has(m.id)) {
      const p = pending.get(m.id);
      clearTimeout(p.timer);
      pending.delete(m.id);
      p.resolve({ ok: !!m.ok, error: m.error ? String(m.error).slice(0, 200) : null });
    } else if (m.type === 'delivery') {
      // Radio-level report from the phone: state is "sent", "delivered" or "failed".
      const entry = history.find((h) => h.id === m.id);
      if (!entry) return;
      if (m.state === 'failed') fail(entry, m.error);
      else if (m.state === 'sent' || m.state === 'delivered') advance(entry, m.state);
    } else if (m.type === 'incoming') {
      addIncoming(m);
    }
  });
  ws.on('close', () => {
    if (device === me) { device = null; broadcast('status'); }
    console.log('phone disconnected');
  });
  ws.on('error', () => {});
});

// Drop dead connections (phone lost network without a clean close).
setInterval(() => {
  wss.clients.forEach((ws) => {
    if (!ws.isAlive) return ws.terminate();
    ws.isAlive = false;
    try { ws.ping(); } catch {}
  });
}, 30000);

server.listen(PORT, () => console.log(`SMS relay listening on :${PORT}`));

export { server };
