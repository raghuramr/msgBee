import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { WebSocket } from 'ws';
import { createRelay } from './server.mjs';

const ROOM = 'a'.repeat(64);

async function start(options) {
  const relay = createRelay(options);
  relay.server.listen(0);
  await once(relay.server, 'listening');
  return { relay, base: `127.0.0.1:${relay.server.address().port}` };
}
async function client(base, role, origin) {
  const ws = new WebSocket(`ws://${base}/link`, origin ? { origin } : {});
  const inbox = [];
  const waiting = [];
  ws.on('message', (data) => { const frame = JSON.parse(data); waiting.length ? waiting.shift()(frame) : inbox.push(frame); });
  await once(ws, 'open');
  if (role) ws.send(JSON.stringify({ t: 'join', room: ROOM, role }));
  const next = () => inbox.length ? Promise.resolve(inbox.shift()) : new Promise((resolve) => waiting.push(resolve));
  return { ws, next, send: (frame) => ws.send(JSON.stringify(frame)) };
}

test('forwards between peers and queues for an absent one', async (t) => {
  const { relay, base } = await start();
  t.after(() => relay.close());
  const phone = await client(base, 'phone');
  assert.deepEqual(await phone.next(), { t: 'peer', present: false });
  phone.send({ t: 'msg', n: 1, iv: 'x', box: 'queued' });
  await new Promise((r) => setTimeout(r, 50));
  const web = await client(base, 'web');
  assert.equal((await web.next()).box, 'queued');
  assert.deepEqual(await web.next(), { t: 'peer', present: true });
  web.send({ t: 'msg', n: 1, iv: 'x', box: 'reply' });
  assert.deepEqual(await phone.next(), { t: 'peer', present: true });
  assert.equal((await phone.next()).box, 'reply');
});

test('refuses other sites and malformed joins', async (t) => {
  const { relay, base } = await start();
  t.after(() => relay.close());
  await assert.rejects(client(base, null, 'https://evil.example'));
  const bad = await client(base, null);
  bad.send({ t: 'join', room: 'short', role: 'web' });
  const [code] = await once(bad.ws, 'close');
  assert.equal(code, 4002);
});

test('serves only the web app, with a strict policy', async (t) => {
  const { relay, base } = await start();
  t.after(() => relay.close());
  const page = await fetch(`http://${base}/`);
  assert.equal(page.status, 200);
  assert.match(page.headers.get('content-security-policy'), /default-src 'none'; script-src 'self'/);
  assert.equal((await fetch(`http://${base}/..%2frelay%2fserver.mjs`)).status, 404);
  assert.equal((await fetch(`http://${base}/%2e%2e/%2e%2e/etc/passwd`)).status, 404);
});
