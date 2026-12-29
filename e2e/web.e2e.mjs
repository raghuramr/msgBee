// Real browser + real relay + the phone's real Kotlin link code, on a demo inbox.
// SIM_CLASSPATH="$(gradle -q :core:printSimulatorClasspath)" node e2e/web.e2e.mjs
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createRequire } from 'node:module';
import { createRelay } from '../relay/server.mjs';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');
const jsQrPath = require.resolve('jsqr');
const shots = process.env.SHOTS;

const relay = createRelay();
relay.server.listen(0);
await once(relay.server, 'listening');
const url = `http://localhost:${relay.server.address().port}`;

const sim = spawn('java', ['-cp', process.env.SIM_CLASSPATH, 'com.msgbee.core.PhoneSimulatorKt', `${url.replace('http', 'ws')}/link`]);
const lines = [];
let buffered = '';
sim.stdout.on('data', (data) => {
  buffered += data;
  const parts = buffered.split('\n');
  buffered = parts.pop();
  lines.push(...parts);
});
sim.stderr.on('data', (data) => process.stderr.write(data));
async function said(prefix) {
  for (let i = 0; i < 200; i++) {
    const index = lines.findIndex((line) => line.startsWith(prefix));
    if (index >= 0) return lines.splice(index, 1)[0];
    await new Promise((r) => setTimeout(r, 50));
  }
  throw new Error(`Phone never printed ${prefix}: ${lines.join(' | ')}`);
}
const tell = (line) => sim.stdin.write(`${line}\n`);

const browser = await chromium.launch();
const problems = [];
const sent = [];
try {
  await said('READY');
  const context = await browser.newContext({ viewport: { width: 1280, height: 800 }, deviceScaleFactor: 2 });
  const page = await context.newPage();
  page.on('pageerror', (error) => problems.push(error.message));
  page.on('console', (m) => ['error', 'warning'].includes(m.type()) && problems.push(m.text()));
  page.on('websocket', (ws) => ws.on('framesent', (f) => sent.push(f.payload)));
  const shot = async (name) => shots && page.screenshot({ path: `${shots}/${name}.png`, animations: 'disabled' });

  // Link by QR: decode what is on screen, exactly as the phone's camera would.
  await page.goto(url);
  await page.locator('#qr svg').waitFor();
  await shot('1-link');
  const png = await page.locator('#qr').screenshot();
  const reader = await browser.newPage();
  await reader.addScriptTag({ path: jsQrPath });
  const decoded = await reader.evaluate(async (data) => {
    const image = new Image();
    image.src = `data:image/png;base64,${data}`;
    await image.decode();
    const canvas = Object.assign(document.createElement('canvas'), { width: image.width, height: image.height });
    const context = canvas.getContext('2d');
    context.drawImage(image, 0, 0);
    return jsQR(context.getImageData(0, 0, image.width, image.height).data, image.width, image.height)?.data;
  }, png.toString('base64'));
  await reader.close();
  const qr = new URL(decoded);
  assert.equal(qr.protocol, 'msgbee:');
  tell(`pair ${qr.searchParams.get('k')}`);
  await said('PAIRING');

  const safety = (await said('SAS')).split(' ')[1];
  await page.locator('#safety').filter({ hasText: /\d/ }).waitFor();
  assert.equal((await page.locator('#safety').textContent()).replace(' ', ''), safety, 'safety numbers match');
  await page.locator('#app').waitFor();
  await page.locator('.row').first().waitFor();

  // Privacy: codes are hidden, spam is not shared, nothing readable crosses the wire.
  const everything = await page.locator('body').textContent();
  assert.ok(!everything.includes('482913'), 'OTP is withheld from the browser');
  assert.ok(!everything.includes('sbi-kyc'), 'spam is never shared');

  await page.locator('.row', { hasText: '+919876543210' }).click();
  await page.locator('#draft').fill('See you there <img src=x onerror=alert(1)>');
  await page.locator('#draft').press('Enter');
  await said('SEND +919876543210');
  await page.locator('.msg.out small', { hasText: '✓✓' }).last().waitFor();
  assert.equal(await page.locator('#messages img').count(), 0, 'message text is never parsed as HTML');
  assert.ok(sent.every((frame) => !String(frame).includes('See you there')), 'relay only sees ciphertext');

  tell('incoming');
  await page.locator('.msg.in .bubble', { hasText: 'On my way!' }).waitFor();
  await shot('2-thread');

  await page.locator('#draft').fill('Happy New Year! 🎉');
  await page.locator('#later').click();
  await shot('3-schedule');
  await page.locator('#schedule-confirm').click();
  await page.locator('.msg.out small', { hasText: 'Scheduled for' }).waitFor();
  await page.locator('.cat', { hasText: 'Scheduled' }).click();
  await page.locator('.scheduled', { hasText: 'Happy New Year' }).getByRole('button', { name: 'Cancel' }).click();
  await page.locator('.scheduled').waitFor({ state: 'detached' });

  await page.locator('.cat', { hasText: 'Money' }).click();
  await page.locator('.row', { hasText: 'HDFCBK' }).click();
  await shot('4-money');

  // The link survives a reload without showing a QR code again.
  await page.reload();
  await page.locator('.row').first().waitFor();
  await page.locator('.cat', { hasText: 'All' }).click();
  await page.locator('.row', { hasText: '+919876543210' }).click();
  await page.locator('#draft').fill('After reload');
  await page.locator('#draft').press('Enter');
  await said('SEND +919876543210: After reload');

  await page.emulateMedia({ colorScheme: 'dark' });
  await page.locator('.msg.out small', { hasText: '✓✓' }).last().waitFor();
  await shot('5-dark');
  await page.setViewportSize({ width: 390, height: 780 });
  await page.locator('#back').click();
  assert.ok(await page.evaluate(() => document.querySelector('#unlink').getBoundingClientRect().right <= innerWidth), 'header fits a phone');
  await shot('6-narrow');
  await page.setViewportSize({ width: 1280, height: 800 });

  page.once('dialog', (dialog) => dialog.accept());
  await page.locator('#unlink').click();
  await page.locator('#qr svg').waitFor();

  // Link again, this time typing a key that the phone generated.
  tell('newkey');
  const key = (await said('PAIRING')).split(' ')[1];
  await page.locator('#key').fill(key.toLowerCase());
  await page.locator('#key-form button').click();
  await page.locator('#app').waitFor();

  assert.deepEqual(problems, [], 'no console errors');
  console.log('PASS: link by QR and by key, sync, privacy, send, deliver, schedule, cancel, reload, unlink');
} finally {
  tell('quit');
  sim.kill();
  await browser.close();
  relay.close();
}
