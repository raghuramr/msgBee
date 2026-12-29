// Link protocol v1, browser half. Mirrors core/.../link/Crypto.kt and PhoneLink.kt.
const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
const utf8 = new TextEncoder();
const text = new TextDecoder();
const subtle = globalThis.crypto.subtle;

export const b64 = (bytes) => {
  let binary = '';
  for (const byte of new Uint8Array(bytes)) binary += String.fromCharCode(byte);
  return btoa(binary);
};
export const unb64 = (value) => Uint8Array.from(atob(value), (c) => c.charCodeAt(0));
const hex = (bytes) => Array.from(new Uint8Array(bytes), (b) => b.toString(16).padStart(2, '0')).join('');
const concat = (a, b) => { const out = new Uint8Array(a.length + b.length); out.set(a); out.set(b, a.length); return out; };
const random = (n) => globalThis.crypto.getRandomValues(new Uint8Array(n));

export const newCode = () => Array.from(random(16), (b) => ALPHABET[b & 31]).join('');
export const formatCode = (code) => code.match(/.{1,4}/g).join('-');
export function normalizeCode(input) {
  const code = input.toUpperCase().replace(/O/g, '0').replace(/[IL]/g, '1').replace(/[\s-]/g, '');
  return code.length === 16 && [...code].every((c) => ALPHABET.includes(c)) ? code : null;
}

async function hkdf(ikm, salt, info, length = 32) {
  const key = await subtle.importKey('raw', ikm, 'HKDF', false, ['deriveBits']);
  return new Uint8Array(await subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt, info: utf8.encode(info) }, key, length * 8));
}
// Keys are imported as non-extractable: script can use them but never read them back out.
const aesKey = (raw) => subtle.importKey('raw', raw, 'AES-GCM', false, ['encrypt', 'decrypt']);

async function seal(key, value, aad) {
  const iv = random(12);
  const box = await subtle.encrypt({ name: 'AES-GCM', iv, additionalData: utf8.encode(aad) }, key, utf8.encode(JSON.stringify(value)));
  return { iv: b64(iv), box: b64(box) };
}
async function open(key, frame, aad) {
  const plain = await subtle.decrypt({ name: 'AES-GCM', iv: unb64(frame.iv), additionalData: utf8.encode(aad) }, key, unb64(frame.box));
  return JSON.parse(text.decode(plain));
}

export async function startPairing(code) {
  const secret = utf8.encode(code);
  const salt = utf8.encode('msgbee-link-v1');
  const authRaw = await hkdf(secret, salt, 'auth');
  const keys = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, false, ['deriveBits']);
  const publicRaw = new Uint8Array(await subtle.exportKey('raw', keys.publicKey));
  return { room: hex(await hkdf(secret, salt, 'room')), authRaw, authKey: await aesKey(authRaw), keys, publicRaw };
}

export const helloFrame = async (pairing, name) =>
  ({ t: 'hello', ...(await seal(pairing.authKey, { pub: b64(pairing.publicRaw), name }, 'hello|web')) });

export async function acceptHello(pairing, frame) {
  const hello = await open(pairing.authKey, frame, 'hello|phone');
  const phonePub = unb64(hello.pub);
  const peer = await subtle.importKey('raw', phonePub, { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const shared = new Uint8Array(await subtle.deriveBits({ name: 'ECDH', public: peer }, pairing.keys.privateKey, 256));
  const salt = new Uint8Array(await subtle.digest('SHA-256', concat(phonePub, pairing.publicRaw)));
  const master = await hkdf(concat(shared, pairing.authRaw), salt, 'session');
  const sas = await hkdf(master, salt, 'sas', 4);
  return {
    device: String(hello.name || 'Phone').slice(0, 60),
    safetyNumber: String(sas.reduce((n, b) => n * 256 + b, 0) % 1_000_000).padStart(6, '0'),
    session: {
      recvKey: await aesKey(await hkdf(master, salt, 'phone-to-web')),
      sendKey: await aesKey(await hkdf(master, salt, 'web-to-phone')),
      room: hex(await hkdf(master, salt, 'room')),
      lastIn: 0,
      nextOut: 1,
    },
  };
}

export async function sealMessage(session, payload) {
  const n = session.nextOut++;
  return { t: 'msg', n, ...(await seal(session.sendKey, payload, `msg|w2p|${n}`)) };
}

/** Returns null for replayed frames; throws if a frame was forged or altered. */
export async function openMessage(session, frame) {
  if (!Number.isSafeInteger(frame.n) || frame.n <= session.lastIn) return null;
  const payload = await open(session.recvKey, frame, `msg|p2w|${frame.n}`);
  session.lastIn = frame.n;
  return payload;
}
