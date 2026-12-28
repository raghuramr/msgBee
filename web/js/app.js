// UI. Message text is attacker-controlled, so everything is built with textContent, never innerHTML.
import { Link } from './link.js';
import { newCode, normalizeCode } from './protocol.js';
import qrcode from './qrcode.js';

const $ = (id) => document.getElementById(id);
const el = (tag, className, content) => {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (content !== undefined) node.textContent = content;
  return node;
};

const CATEGORIES = [
  ['ALL', 'All', '⬢'], ['PERSONAL', 'Personal', '👤'], ['TRANSACTIONS', 'Money', '₹'], ['OTP', 'OTPs', '🔑'],
  ['ORDERS', 'Orders & travel', '📦'], ['UPDATES', 'Updates', '🔔'], ['PROMOTIONS', 'Promotions', '🏷'],
  ['SCHEDULED', 'Scheduled', '🕑'],
];

const shownBubbles = new Set();
const state = { messages: new Map(), outbox: new Map(), category: 'ALL', thread: null, search: '', online: false };

const keyOf = (address) => {
  const digits = address.replace(/[\s()-]/g, '');
  if (/^\+?\d{10,}$/.test(digits)) return digits.slice(-10);
  return address.toUpperCase().replace(/^[A-Z]{2}-/, '').replace(/-[PSTG]$/, '');
};
const clock = (ts) => new Date(ts).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
const stamp = (ts) => {
  const date = new Date(ts);
  return date.toDateString() === new Date().toDateString() ? clock(ts) : date.toLocaleDateString([], { day: 'numeric', month: 'short' });
};
const canReply = (address) => /^\+?[\d\s()-]{10,}$/.test(address);

const link = new Link({
  status(status) {
    state.online = status === 'online';
    $('status').dataset.state = status;
    $('status').textContent = status === 'online' ? 'Phone connected' : status === 'waiting' ? 'Waiting for your phone' : 'Reconnecting';
  },
  confirm({ device, safetyNumber }) {
    $('pair-choose').hidden = true;
    $('pair-confirm').hidden = false;
    $('confirm-device').textContent = device;
    $('safety').textContent = `${safetyNumber.slice(0, 3)} ${safetyNumber.slice(3)}`;
  },
  linked() { showApp(); },
  unlinked(reason) {
    state.messages.clear();
    state.outbox.clear();
    state.thread = null;
    shownBubbles.clear();
    showPairing(reason);
  },
  payload(payload) {
    if (payload.type === 'snapshot') {
      if (payload.first) { state.messages.clear(); state.outbox.clear(); $('device').textContent = payload.device; }
      for (const m of payload.messages) state.messages.set(`${m.incoming}-${m.id}`, m);
      for (const item of payload.outbox || []) state.outbox.set(item.id, item);
    } else if (payload.type === 'message') {
      const message = payload.message;
      state.messages.set(`${message.incoming}-${message.id}`, message);
      notify(message);
      // Already on screen means already read.
      if (message.incoming && !message.read && keyOf(message.address) === state.thread && document.hasFocus()) {
        message.read = true;
        link.command({ type: 'markRead', address: message.address });
      }
    } else if (payload.type === 'outbox') {
      const item = payload.item;
      if (item.status === 'FAILED') toast(item.error || 'The phone could not send that message.', true);
      state.outbox.set(item.id, item);
    }
    render();
  },
});

function showPairing(reason) {
  $('app').hidden = true;
  $('pair').hidden = false;
  $('pair-choose').hidden = false;
  $('pair-confirm').hidden = true;
  $('pair-note').textContent = reason || '';
  rotateCode();
}
function showApp() {
  clearTimeout(rotation);
  $('pair').hidden = true;
  $('app').hidden = false;
  render();
}

// The QR key changes every two minutes and works once.
let rotation;
function rotateCode() {
  clearTimeout(rotation);
  const code = newCode();
  const qr = qrcode(0, 'M');
  qr.addData(`msgbee://link?v=1&k=${code}&h=${encodeURIComponent(location.host)}`);
  qr.make();
  const count = qr.getModuleCount();
  let path = '';
  for (let r = 0; r < count; r++) for (let c = 0; c < count; c++) if (qr.isDark(r, c)) path += `M${c},${r}h1v1h-1z`;
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', `-3 -3 ${count + 6} ${count + 6}`);
  svg.setAttribute('role', 'img');
  svg.setAttribute('aria-label', 'Link QR code');
  const shape = document.createElementNS(svg.namespaceURI, 'path');
  shape.setAttribute('d', path);
  svg.append(shape);
  $('qr').replaceChildren(svg);
  link.pair(code);
  rotation = setTimeout(() => { if (!link.pairing?.candidate) rotateCode(); }, 120_000);
}

function threads() {
  const map = new Map();
  for (const m of state.messages.values()) add(m.address, { ts: m.ts, body: m.body, m });
  for (const o of state.outbox.values()) if (o.status !== 'CANCELLED') add(o.to, { ts: o.sendAt, body: o.body, o });
  function add(address, entry) {
    const key = keyOf(address);
    const thread = map.get(key) || { key, address, entries: [], unread: 0, categories: new Set(), warned: false, latest: 0 };
    thread.entries.push(entry);
    thread.latest = Math.max(thread.latest, Math.min(entry.ts, Date.now()));
    if (entry.m) {
      thread.categories.add(entry.m.category);
      if (entry.m.incoming && !entry.m.read) thread.unread++;
      if (entry.m.warnings) thread.warned = true;
    }
    map.set(key, thread);
  }
  for (const t of map.values()) t.entries.sort((a, b) => a.ts - b.ts);
  return [...map.values()].sort((a, b) => b.latest - a.latest);
}

function render() {
  if ($('app').hidden) return;
  const all = threads();
  $('rail').replaceChildren(...CATEGORIES.map(([id, label, icon]) => {
    const button = el('button', id === state.category ? 'cat active' : 'cat');
    button.append(el('span', 'cat-icon', icon), el('span', 'cat-label', label));
    const count = id === 'SCHEDULED'
      ? [...state.outbox.values()].filter((o) => o.status === 'SCHEDULED').length
      : all.filter((t) => id === 'ALL' || t.categories.has(id)).reduce((n, t) => n + t.unread, 0);
    if (count) button.append(el('span', 'badge', count));
    button.onclick = () => { state.category = id; render(); };
    return button;
  }));
  state.category === 'SCHEDULED' ? renderScheduled() : renderList(all);
  renderThread(all.find((t) => t.key === state.thread));
}

function renderList(all) {
  const query = state.search.toLowerCase();
  const shown = all.filter((t) =>
    (state.category === 'ALL' || t.categories.has(state.category)) &&
    (!query || t.address.toLowerCase().includes(query) || t.entries.some((e) => e.body.toLowerCase().includes(query))));
  const rows = shown.map((t) => {
    const last = t.entries.at(-1);
    const row = el('button', t.key === state.thread ? 'row active' : 'row');
    const avatar = el('span', 'hex', canReply(t.address) ? '👤' : t.key.slice(0, 2));
    avatar.style.setProperty('--hue', [...t.key].reduce((h, c) => (h * 31 + c.charCodeAt(0)) % 360, 7));
    const main = el('span', 'row-main');
    const top = el('span', 'row-top');
    top.append(el('strong', '', t.address), el('time', '', stamp(last.ts)));
    main.append(top, el('span', 'preview', `${t.warned ? '⚠ ' : ''}${last.body}`));
    row.append(avatar, main);
    if (t.unread) row.append(el('span', 'badge', t.unread));
    row.onclick = () => {
      state.thread = t.key;
      if (t.unread) {
        for (const e of t.entries) if (e.m) e.m.read = true;
        link.command({ type: 'markRead', address: t.address });
      }
      render();
      $('messages').scrollTop = $('messages').scrollHeight;
    };
    return row;
  });
  $('list').replaceChildren(...(rows.length ? rows : [el('p', 'empty', query ? 'Nothing matches that search.' : 'No messages here yet.')]));
}

function renderScheduled() {
  const items = [...state.outbox.values()].filter((o) => o.status === 'SCHEDULED').sort((a, b) => a.sendAt - b.sendAt);
  const rows = items.map((o) => {
    const card = el('div', 'scheduled');
    const cancel = el('button', 'ghost', 'Cancel');
    cancel.onclick = () => link.command({ type: 'cancel', id: o.id });
    card.append(el('strong', '', o.to), el('time', '', `${new Date(o.sendAt).toLocaleDateString([], { weekday: 'short', day: 'numeric', month: 'short' })}, ${clock(o.sendAt)}`), el('p', '', o.body), cancel);
    return card;
  });
  $('list').replaceChildren(...(rows.length ? rows : [el('p', 'empty', 'Nothing scheduled. Use the clock button next to Send.')]));
}

function renderThread(thread) {
  $('app').classList.toggle('in-thread', !!thread);
  $('thread-empty').hidden = !!thread;
  $('thread').hidden = !thread;
  if (!thread) return;
  $('thread-name').textContent = thread.address;
  const nodes = thread.entries.map((entry) => {
    const { m, o } = entry;
    const out = o || !m.incoming;
    const wrap = el('div', out ? 'msg out' : 'msg in');
    // Animate a bubble only the first time it appears, not on every redraw.
    const id = o ? o.id : `${m.incoming}-${m.id}`;
    if (!shownBubbles.has(id)) wrap.classList.add('fresh');
    shownBubbles.add(id);
    if (m?.warnings) {
      const warning = el('div', 'warning');
      warning.append(el('strong', '', '⚠ This looks like a scam'), ...m.warnings.map((w) => el('span', '', w)));
      wrap.append(warning);
    }
    // Links are deliberately left as plain text.
    const bubble = el('div', m?.hidden ? 'bubble hidden-code' : 'bubble', entry.body);
    if (m?.otp) {
      const copy = el('button', 'copy', `Copy ${m.otp}`);
      copy.onclick = () => navigator.clipboard.writeText(m.otp).then(() => toast('Code copied'));
      bubble.append(copy);
    }
    const meta = o
      ? { SCHEDULED: `🕑 Scheduled for ${stamp(o.sendAt)} ${clock(o.sendAt)}`, SENDING: 'Sending…', SENT: `${clock(o.sendAt)} ✓`, DELIVERED: `${clock(o.sendAt)} ✓✓`, FAILED: `Not sent: ${o.error || 'unknown error'}` }[o.status]
      : `${stamp(m.ts)} ${clock(m.ts) === stamp(m.ts) ? '' : clock(m.ts)}`.trim();
    wrap.append(bubble, el('small', o?.status === 'FAILED' ? 'failed' : '', meta));
    return wrap;
  });
  const box = $('messages');
  const atEnd = box.scrollHeight - box.scrollTop - box.clientHeight < 60;
  box.replaceChildren(...nodes);
  if (atEnd) box.scrollTop = box.scrollHeight;
  const replyable = canReply(thread.address);
  $('composer').hidden = !replyable;
  $('no-reply').hidden = replyable;
}

async function send(to, body, sendAt) {
  if (!canReply(to)) return toast('Enter a phone number with at least 10 digits.', true), false;
  if (!body.trim()) return false;
  const command = await link.send(to, body, sendAt);
  state.outbox.set(command.id, { id: command.id, to, body, sendAt: sendAt || Date.now(), status: sendAt ? 'SCHEDULED' : 'SENDING' });
  if (!state.online) toast('Your phone is offline. It will send when it reconnects.');
  else if (sendAt) toast(`Scheduled for ${stamp(sendAt)} ${clock(sendAt)}`);
  state.thread = keyOf(to);
  render();
  $('messages').scrollTop = $('messages').scrollHeight;
  return true;
}

function toast(message, error) {
  const node = el('div', error ? 'toast error' : 'toast', message);
  $('toasts').append(node);
  setTimeout(() => node.remove(), 4500);
}

function notify(message) {
  if (!message.incoming || document.hasFocus() || globalThis.Notification?.permission !== 'granted') return;
  new Notification(message.address, { body: message.hidden ? 'New verification code on your phone' : message.body, icon: 'icon.svg' });
}

// Scheduling dialog
let scheduleFor = null;
const local = (date) => new Date(date - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
function openSchedule(target) {
  scheduleFor = target;
  const now = new Date();
  const at = (days, hour) => { const d = new Date(now); d.setDate(d.getDate() + days); d.setHours(hour, 0, 0, 0); return d; };
  const presets = [['In 1 hour', new Date(Date.now() + 3600_000)], ['Tonight 8 pm', at(0, 20)], ['Tomorrow 9 am', at(1, 9)], ['Next week', at(7, 9)]]
    .filter(([, when]) => when > now);
  $('presets').replaceChildren(...presets.map(([label, when]) => {
    const chip = el('button', 'chip', label);
    chip.type = 'button';
    chip.onclick = () => { $('schedule-at').value = local(when); };
    return chip;
  }));
  $('schedule-at').min = local(now);
  $('schedule-at').value = local(presets[0][1]);
  $('schedule').showModal();
}

$('composer').onsubmit = async (event) => {
  event.preventDefault();
  const thread = threads().find((t) => t.key === state.thread);
  if (await send(thread.address, $('draft').value)) $('draft').value = '';
};
$('later').onclick = () => openSchedule('thread');
$('new').onclick = () => { $('compose').showModal(); $('compose-to').focus(); };
$('compose-send').onclick = async () => {
  if (await send($('compose-to').value, $('compose-body').value)) { $('compose').close(); $('compose-to').value = $('compose-body').value = ''; }
};
$('compose-later').onclick = () => openSchedule('compose');
$('schedule-confirm').onclick = async () => {
  const at = new Date($('schedule-at').value).getTime();
  if (!(at > Date.now())) return toast('Pick a time in the future.', true);
  const fromCompose = scheduleFor === 'compose';
  const to = fromCompose ? $('compose-to').value : threads().find((t) => t.key === state.thread).address;
  const field = $(fromCompose ? 'compose-body' : 'draft');
  if (await send(to, field.value, at)) { field.value = ''; $('schedule').close(); $('compose').close(); }
};
for (const button of document.querySelectorAll('[data-close]')) button.onclick = () => button.closest('dialog').close();
$('draft').onkeydown = (e) => { if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); $('composer').requestSubmit(); } };
$('search').oninput = (e) => { state.search = e.target.value; render(); };
$('back').onclick = () => { state.thread = null; render(); };
$('unlink').onclick = () => { if (confirm('Unlink this browser from your phone?')) link.unlink(); };
$('alerts').onclick = async () => {
  if (!globalThis.Notification) return toast('This browser has no notifications.', true);
  toast((await Notification.requestPermission()) === 'granted' ? 'Notifications are on' : 'Notifications are blocked', false);
};
$('key-form').onsubmit = (event) => {
  event.preventDefault();
  const code = normalizeCode($('key').value);
  if (!code) { $('pair-note').textContent = 'A key has 16 letters and numbers. Check it and try again.'; return; }
  clearTimeout(rotation);
  $('qr').replaceChildren(el('p', 'empty', 'Connecting with your key…'));
  $('pair-note').textContent = '';
  link.pair(code);
};
$('new-qr').onclick = rotateCode;
$('cancel-confirm').onclick = () => showPairing('');
addEventListener('keydown', (e) => {
  if (e.target.matches('input, textarea') || $('app').hidden || document.querySelector('dialog[open]')) return;
  if (e.key === '/') { e.preventDefault(); $('search').focus(); }
  if (e.key === 'n') { e.preventDefault(); $('new').click(); }
});

if ('serviceWorker' in navigator) navigator.serviceWorker.register('sw.js');
(await link.start()) ? showApp() : showPairing('');
