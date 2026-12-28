// End-to-end check: starts the server, connects a fake phone, exercises login / send / limits.
import { spawn } from 'child_process';
import WebSocket from 'ws';
import assert from 'assert';
import fs from 'fs';
import os from 'os';
import path from 'path';

const PORT = 3911;
const DATA_DIR = fs.mkdtempSync(path.join(os.tmpdir(), 'relay-test-'));
const BASE = `http://127.0.0.1:${PORT}`;
const env = {
  ...process.env, PORT: String(PORT), COOKIE_SECURE: 'false',
  ADMIN_PASSWORD: 'correct-horse-battery', DEVICE_TOKEN: 'device-token-1234567890', API_KEY: 'api-key-xyz',
  SEND_PER_MINUTE: '8', SEND_PER_DAY: '50', SEND_TIMEOUT_MS: '1500', DATA_DIR
};
const srv = spawn('node', ['server.js'], { env, stdio: ['ignore', 'inherit', 'inherit'] });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const post = (path, body, headers = {}) => fetch(BASE + path, {
  method: 'POST', headers: { 'Content-Type': 'application/json', ...headers }, body: JSON.stringify(body)
});

let failures = 0;
async function check(name, fn) {
  try { await fn(); console.log('PASS', name); } catch (e) { failures++; console.log('FAIL', name, '-', e.message); }
}

try {
  await sleep(800);
  let cookie = '';

  await check('unauthenticated send is rejected', async () => {
    assert.equal((await post('/api/send', { to: '+919876543210', text: 'hi' })).status, 401);
  });
  await check('wrong password rejected', async () => {
    assert.equal((await post('/api/login', { password: 'nope' })).status, 401);
  });
  await check('login sets HttpOnly cookie', async () => {
    const r = await post('/api/login', { password: env.ADMIN_PASSWORD });
    assert.equal(r.status, 200);
    const sc = r.headers.get('set-cookie');
    assert.ok(sc.includes('HttpOnly') && sc.includes('SameSite=Strict'));
    cookie = sc.split(';')[0];
  });
  await check('form-encoded post rejected (CSRF guard)', async () => {
    const r = await fetch(BASE + '/api/send', { method: 'POST', headers: { Cookie: cookie, 'Content-Type': 'application/x-www-form-urlencoded' }, body: 'to=1&text=2' });
    assert.equal(r.status, 415);
  });
  await check('send fails with 503 while phone offline', async () => {
    assert.equal((await post('/api/send', { to: '+919876543210', text: 'hi' }, { Cookie: cookie })).status, 503);
  });
  await check('phone with wrong token cannot connect', async () => {
    await new Promise((resolve, reject) => {
      const ws = new WebSocket(`ws://127.0.0.1:${PORT}/device`, { headers: { Authorization: 'Bearer wrong' } });
      ws.on('open', () => reject(new Error('connected with bad token')));
      ws.on('error', () => resolve());
      ws.on('unexpected-response', () => resolve());
    });
  });

  // Fake phone: acknowledges sends, ignores one to test the timeout.
  const received = [];
  const phone = new WebSocket(`ws://127.0.0.1:${PORT}/device`, { headers: { Authorization: `Bearer ${env.DEVICE_TOKEN}` } });
  await new Promise((r) => phone.on('open', r));
  phone.send(JSON.stringify({ type: 'hello', name: 'Test Phone', battery: 77 }));
  phone.on('message', (raw) => {
    const m = JSON.parse(raw.toString());
    received.push(m);
    if (m.text === 'ignore me') return;
    phone.send(JSON.stringify({ type: 'result', id: m.id, ok: m.text !== 'fail me', error: m.text === 'fail me' ? 'Radio off' : undefined }));
  });
  await sleep(200);

  await check('status shows phone online', async () => {
    const r = await fetch(BASE + '/api/status', { headers: { Cookie: cookie } });
    const j = await r.json();
    assert.equal(j.online, true); assert.equal(j.name, 'Test Phone'); assert.equal(j.battery, 77);
  });
  await check('send reaches phone and returns ok', async () => {
    const r = await post('/api/send', { to: '+91 98765-43210', text: 'hello' }, { Cookie: cookie });
    assert.equal(r.status, 200);
    assert.equal(received.at(-1).to, '+919876543210');
  });
  await check('phone failure is reported', async () => {
    const r = await post('/api/send', { to: '+919876543210', text: 'fail me' }, { Cookie: cookie });
    assert.equal(r.status, 502); assert.equal((await r.json()).error, 'Radio off');
  });
  await check('API key works and timeout is reported', async () => {
    const r = await post('/api/send', { to: '+919876543210', text: 'ignore me' }, { Authorization: `Bearer ${env.API_KEY}` });
    assert.equal(r.status, 502);
  });
  // ---- delivery reports ----
  const get = async (path) => (await fetch(BASE + path, { headers: { Cookie: cookie } })).json();
  const statusOf = async (id) => (await get('/api/status')).history.find((h) => h.id === id)?.status;
  let id1, id2;
  await check('web send is "accepted" once the phone takes it', async () => {
    const r = await post('/api/send', { to: '+919876543210', text: 'track me' }, { Cookie: cookie });
    id1 = (await r.json()).id;
    assert.equal(await statusOf(id1), 'accepted');
  });
  await check('delivery reports advance status and never go backwards', async () => {
    phone.send(JSON.stringify({ type: 'delivery', id: id1, state: 'sent' })); await sleep(100);
    assert.equal(await statusOf(id1), 'sent');
    phone.send(JSON.stringify({ type: 'delivery', id: id1, state: 'delivered' })); await sleep(100);
    assert.equal(await statusOf(id1), 'delivered');
    phone.send(JSON.stringify({ type: 'delivery', id: id1, state: 'sent' })); await sleep(100);
    assert.equal(await statusOf(id1), 'delivered');
  });
  await check('radio-level failure is final', async () => {
    const r = await post('/api/send', { to: '+919876543210', text: 'will fail later' }, { Cookie: cookie });
    id2 = (await r.json()).id;
    phone.send(JSON.stringify({ type: 'delivery', id: id2, state: 'failed', error: 'No mobile service' })); await sleep(100);
    phone.send(JSON.stringify({ type: 'delivery', id: id2, state: 'delivered' })); await sleep(100);
    const h = (await get('/api/status')).history.find((x) => x.id === id2);
    assert.equal(h.status, 'failed'); assert.equal(h.error, 'No mobile service');
  });
  await check('delivery report for unknown id is ignored', async () => {
    phone.send(JSON.stringify({ type: 'delivery', id: 'nope', state: 'delivered' })); await sleep(100);
    assert.equal((await get('/api/status')).online, true);
  });

  // ---- incoming messages, live events, read state ----
  const sse = await fetch(BASE + '/api/events', { headers: { Cookie: cookie } });
  const reader = sse.body.getReader();
  const nextEvent = async () => {
    const { value } = await Promise.race([reader.read(), sleep(2000).then(() => ({ value: null }))]);
    return value ? Buffer.from(value).toString() : '';
  };
  await check('events stream rejects anonymous clients', async () => {
    assert.equal((await fetch(BASE + '/api/events')).status, 401);
  });
  await check('incoming message appears in inbox and triggers a live event', async () => {
    await nextEvent(); // initial retry line
    phone.send(JSON.stringify({ type: 'incoming', key: '1:111', from: '+919812345678', body: 'Reply from Asha', ts: Date.now() }));
    const ev = await nextEvent();
    assert.ok(ev.includes('"inbox"'), 'no inbox event: ' + ev);
    const inbox = await get('/api/inbox');
    assert.equal(inbox.messages.length, 1); assert.equal(inbox.unread, 1);
    assert.equal(inbox.messages[0].body, 'Reply from Asha');
  });
  await check('duplicate and malformed incoming messages are ignored', async () => {
    phone.send(JSON.stringify({ type: 'incoming', key: '1:111', from: '+919812345678', body: 'Reply from Asha', ts: Date.now() }));
    phone.send(JSON.stringify({ type: 'incoming', key: '', from: 'x', body: 'no key' }));
    phone.send(JSON.stringify({ type: 'incoming', key: '2:2', from: '', body: 'no sender' }));
    await sleep(200);
    assert.equal((await get('/api/inbox')).messages.length, 1);
  });
  await check('mark read works and anonymous inbox access is blocked', async () => {
    await post('/api/inbox/read', { from: '+919812345678' }, { Cookie: cookie });
    assert.equal((await get('/api/inbox')).unread, 0);
    assert.equal((await fetch(BASE + '/api/inbox')).status, 401);
  });
  await check('state is saved to disk', async () => {
    await sleep(800);
    const saved = JSON.parse(fs.readFileSync(path.join(DATA_DIR, 'state.json'), 'utf8'));
    assert.equal(saved.inbox.length, 1); assert.ok(saved.history.length >= 3);
  });
  reader.cancel().catch(() => {});

  await check('per-minute rate limit kicks in', async () => {
    let last = 0;
    for (let i = 0; i < 10 && last !== 429; i++) {
      last = (await post('/api/send', { to: '+919876543210', text: 'again' + i }, { Cookie: cookie })).status;
    }
    assert.equal(last, 429);
  });
  await check('invalid number rejected', async () => {
    assert.equal((await post('/api/send', { to: 'abc', text: 'x' }, { Cookie: cookie })).status, 400);
  });
  await check('login brute force is throttled', async () => {
    let last = 0;
    for (let i = 0; i < 6; i++) last = (await post('/api/login', { password: 'bad' + i })).status;
    assert.equal(last, 429);
  });
  phone.close();
} finally {
  srv.kill();
  console.log(failures ? `\n${failures} FAILED` : '\nAll passed');
  process.exit(failures ? 1 : 0);
}
