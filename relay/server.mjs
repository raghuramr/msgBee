// The relay is deliberately dumb: it pairs two sockets by an unguessable room id and forwards
// frames it cannot read. It keeps nothing on disk and logs no payloads.
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { extname, join, normalize, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { WebSocketServer } from 'ws';

const TYPES = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml', '.png': 'image/png', '.webp': 'image/webp', '.webmanifest': 'application/manifest+json',
};

export function createRelay({
  webRoot = fileURLToPath(new URL('../web', import.meta.url)),
  maxFrame = 256 * 1024,
  queueLimit = 4 * 1024 * 1024,
  queueTtlMs = 24 * 3600 * 1000,
  maxRooms = 5000,
  framesPerMinute = 600,
  trustProxy = false,
  /**
   * Origins allowed to open a WebSocket. Empty means "only same-origin" (self-hosted).
   * Set this to the Vercel domain (and any preview URLs) when the web app is served separately.
   */
  allowedOrigins = [],
} = {}) {
  const rooms = new Map(); // id -> { phone, web, queue: {phone: [], web: []}, touched }

  const server = createServer(async (req, res) => {
    const headers = {
      'Content-Security-Policy': "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; manifest-src 'self'; worker-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
      'X-Content-Type-Options': 'nosniff',
      'Referrer-Policy': 'no-referrer',
      'Permissions-Policy': 'camera=(), microphone=(), geolocation=()',
      'Strict-Transport-Security': 'max-age=63072000; includeSubDomains',
      'Cache-Control': 'no-cache',
    };
    try {
      let path = decodeURIComponent(new URL(req.url, 'http://x').pathname);
      if (path === '/healthz') { res.writeHead(200, headers).end('ok'); return; }
      if (path.endsWith('/')) path += 'index.html';
      const file = join(webRoot, normalize(path));
      if (req.method !== 'GET' || !file.startsWith(webRoot + sep) || !TYPES[extname(file)]) throw new Error('nope');
      const body = await readFile(file);
      res.writeHead(200, { ...headers, 'Content-Type': TYPES[extname(file)] }).end(body);
    } catch {
      res.writeHead(404, headers).end('Not found');
    }
  });

  const wss = new WebSocketServer({ noServer: true, maxPayload: maxFrame });
  const perAddress = new Map();

  server.on('upgrade', (req, socket, head) => {
    const address = (trustProxy && req.headers['x-forwarded-for']?.split(',').pop().trim()) || req.socket.remoteAddress;
    // Browsers always send Origin; other sites must not be able to drive the relay from a visitor's tab.
    const origin = req.headers.origin;
    let okOrigin = true;
    if (origin) {
      try {
        const host = new URL(origin).host;
        okOrigin = host === req.headers.host || allowedOrigins.includes(origin) || allowedOrigins.includes(host);
      } catch { okOrigin = false; }
    }
    if (new URL(req.url, 'http://x').pathname !== '/link' || !okOrigin || (perAddress.get(address) || 0) >= 20) {
      socket.destroy();
      return;
    }
    perAddress.set(address, (perAddress.get(address) || 0) + 1);
    wss.handleUpgrade(req, socket, head, (ws) => {
      ws.on('close', () => {
        const left = perAddress.get(address) - 1;
        if (left) perAddress.set(address, left); else perAddress.delete(address);
      });
      accept(ws);
    });
  });

  const tell = (ws, message) => ws?.readyState === 1 && ws.send(JSON.stringify(message));

  function accept(ws) {
    let room = null;
    let role = null;
    let count = 0;
    ws.alive = true;
    ws.on('pong', () => { ws.alive = true; });
    ws.on('error', () => ws.terminate());
    const meter = setInterval(() => { count = 0; }, 60_000);
    const joinDeadline = setTimeout(() => ws.close(4000, 'join first'), 10_000);

    ws.on('message', (data, binary) => {
      if (binary || ++count > framesPerMinute) { ws.close(4008, 'slow down'); return; }
      let frame;
      try { frame = JSON.parse(data.toString()); } catch { ws.close(4002, 'bad frame'); return; }
      if (frame?.t === 'join') {
        if (!/^[0-9a-f]{64}$/.test(frame.room) || !['phone', 'web'].includes(frame.role)) { ws.close(4002, 'bad join'); return; }
        leave();
        if (!rooms.has(frame.room) && rooms.size >= maxRooms) { ws.close(4013, 'busy'); return; }
        clearTimeout(joinDeadline);
        role = frame.role;
        room = frame.room;
        const entry = rooms.get(room) || { phone: null, web: null, queue: { phone: [], web: [] }, touched: 0 };
        rooms.set(room, entry);
        entry.touched = Date.now();
        const previous = entry[role];
        entry[role] = ws;
        if (previous && previous !== ws) previous.close(4001, 'replaced');
        const other = entry[role === 'phone' ? 'web' : 'phone'];
        for (const queued of entry.queue[role].splice(0)) ws.send(queued);
        tell(ws, { t: 'peer', present: !!other });
        tell(other, { t: 'peer', present: true });
        return;
      }
      const entry = room && rooms.get(room);
      if (!entry || entry[role] !== ws || !['hello', 'msg'].includes(frame?.t)) return;
      entry.touched = Date.now();
      const target = role === 'phone' ? 'web' : 'phone';
      const text = data.toString();
      if (entry[target]?.readyState === 1) entry[target].send(text);
      else if (frame.t === 'msg') {
        const queue = entry.queue[target];
        queue.push(text);
        let size = queue.reduce((sum, item) => sum + item.length, 0);
        while (size > queueLimit) size -= queue.shift().length;
      }
    });

    function leave() {
      const entry = room && rooms.get(room);
      if (entry && entry[role] === ws) {
        entry[role] = null;
        tell(entry[role === 'phone' ? 'web' : 'phone'], { t: 'peer', present: false });
        if (!entry.phone && !entry.web && !entry.queue.phone.length && !entry.queue.web.length) rooms.delete(room);
      }
      room = null;
    }
    ws.on('close', () => { clearInterval(meter); clearTimeout(joinDeadline); leave(); });
  }

  const sweep = setInterval(() => {
    for (const ws of wss.clients) {
      if (!ws.alive) { ws.terminate(); continue; }
      ws.alive = false;
      ws.ping();
    }
    for (const [id, entry] of rooms) {
      if (!entry.phone && !entry.web && Date.now() - entry.touched > queueTtlMs) rooms.delete(id);
    }
  }, 30_000);
  sweep.unref();

  server.on('close', () => clearInterval(sweep));
  return {
    server,
    rooms,
    close() { for (const ws of wss.clients) ws.terminate(); server.close(); },
  };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const port = Number(process.env.PORT || 8787);
  const { server } = createRelay({
    webRoot: process.env.WEB_ROOT || undefined,
    trustProxy: process.env.TRUST_PROXY === '1',
    allowedOrigins: (process.env.ALLOWED_ORIGINS || '').split(',').map(s => s.trim()).filter(Boolean),
  });
  server.listen(port, () => console.log(`msgBee relay on http://localhost:${port}`));
}
