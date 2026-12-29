// Keeps one socket to the relay and turns frames into events. All frames are handled in order.
import * as protocol from './protocol.js';
import * as store from './store.js';

const IDLE_UNLINK_MS = 14 * 24 * 3600 * 1000;

export class Link {
  constructor(handlers) {
    this.on = handlers;
    this.session = null;
    this.pairing = null;
    this.pending = new Map();
    this.socket = null;
    this.queue = Promise.resolve();
    this.retry = 1000;
  }

  async start() {
    const saved = await store.load('session');
    if (saved && Date.now() - saved.usedAt > IDLE_UNLINK_MS) await store.clear();
    else if (saved) {
      this.session = saved;
      this.pending = new Map((await store.load('pending')) || []);
      this.connect();
      return true;
    }
    return false;
  }

  async pair(code) {
    this.session = null;
    this.pairing = await protocol.startPairing(code);
    this.pairing.code = code;
    if (this.socket?.readyState === WebSocket.OPEN) this.join(); else this.connect();
  }

  /**
   * Where to reach the relay. Reads the <script id="msgbee-config">{"relay":"wss://..."}</script>
   * block in index.html — set it when the web app is hosted separately from the relay (e.g. the
   * static site on Vercel, the relay on Fly.io). Otherwise falls back to same-origin /link.
   */
  relayUrl() {
    const configured = (() => {
      try { return JSON.parse(document.getElementById('msgbee-config')?.textContent || '{}').relay; }
      catch { return ''; }
    })();
    if (configured) return configured;
    const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
    return `${scheme}://${location.host}/link`;
  }

  connect() {
    if (this.socket && this.socket.readyState <= WebSocket.OPEN) return;
    const socket = new WebSocket(this.relayUrl());
    this.socket = socket;
    // Expose where the socket connects so Settings can display it.
    this.on.relay?.(socket.url);
    socket.onopen = () => { this.retry = 1000; this.join(); };
    socket.onmessage = (event) => {
      this.queue = this.queue.then(() => this.receive(event.data)).catch((error) => console.warn('Dropped a frame', error));
    };
    socket.onclose = () => {
      if (socket !== this.socket) return;
      this.on.status('offline');
      if (this.session || this.pairing) {
        setTimeout(() => this.connect(), this.retry);
        this.retry = Math.min(this.retry * 2, 30000);
      }
    };
  }

  join() {
    const room = this.session?.room || this.pairing?.room;
    if (room) this.raw({ t: 'join', room, role: 'web' });
  }

  raw(frame) {
    if (this.socket?.readyState === WebSocket.OPEN) this.socket.send(JSON.stringify(frame));
  }

  async receive(data) {
    const frame = JSON.parse(data);
    if (frame.t === 'peer') {
      this.on.status(frame.present ? 'online' : 'waiting');
      if (!frame.present) return;
      if (this.session) {
        await this.command({ type: 'sync' });
        for (const command of this.pending.values()) await this.command(command);
      } else if (this.pairing) this.raw(await protocol.helloFrame(this.pairing, browserName()));
    } else if (frame.t === 'hello' && this.pairing && !this.pairing.candidate) {
      this.pairing.candidate = await protocol.acceptHello(this.pairing, frame);
      this.on.confirm(this.pairing.candidate);
    } else if (frame.t === 'msg') {
      const session = this.session || this.pairing?.candidate?.session;
      if (!session) return;
      const payload = await protocol.openMessage(session, frame);
      if (payload) await this.handle(payload, session);
    }
  }

  async handle(payload, session) {
    if (!this.session) {
      if (payload.type === 'approved') {
        this.session = { ...session, device: this.pairing.candidate.device, usedAt: Date.now() };
        this.pairing = null;
        await store.save('session', this.session);
        this.on.linked();
        this.join();
      } else if (payload.type === 'rejected') {
        this.pairing = null;
        this.on.unlinked('The phone declined this browser.');
      }
      return;
    }
    await this.persist();
    if (payload.type === 'unlinked') return this.forget('This browser was unlinked from the phone.');
    if (payload.type === 'outbox') await this.settle([payload.item]);
    if (payload.type === 'snapshot') await this.settle(payload.outbox || []);
    this.on.payload(payload);
  }

  async settle(items) {
    let changed = false;
    for (const item of items) changed = this.pending.delete(item.id) || changed;
    if (changed) await store.save('pending', [...this.pending]);
  }

  async persist() {
    this.session.usedAt = Date.now();
    await store.save('session', this.session);
  }

  async command(payload) {
    if (!this.session) return;
    const frame = await protocol.sealMessage(this.session, payload);
    await this.persist(); // the counter must be saved before the frame leaves
    this.raw(frame);
  }

  /** Sends are remembered until the phone acknowledges them; the phone ignores repeats. */
  async send(to, body, sendAt) {
    const command = { type: 'send', id: crypto.randomUUID(), to, body, ...(sendAt && { sendAt }) };
    this.pending.set(command.id, command);
    await store.save('pending', [...this.pending]);
    await this.command(command);
    return command;
  }

  async forget(reason) {
    this.session = null;
    this.pairing = null;
    this.pending.clear();
    await store.clear();
    this.socket?.close();
    this.on.unlinked(reason);
  }

  async unlink() {
    await this.command({ type: 'unlink' });
    await this.forget('');
  }
}

function browserName() {
  const ua = navigator.userAgent;
  const browser = /Edg\//.test(ua) ? 'Edge' : /Firefox\//.test(ua) ? 'Firefox' : /Chrome\//.test(ua) ? 'Chrome' : /Safari\//.test(ua) ? 'Safari' : 'Browser';
  const os = /Windows/.test(ua) ? 'Windows' : /Mac OS/.test(ua) ? 'Mac' : /Android/.test(ua) ? 'Android' : /iPhone|iPad/.test(ua) ? 'iPhone' : /Linux/.test(ua) ? 'Linux' : 'computer';
  return `${browser} on ${os}`;
}
