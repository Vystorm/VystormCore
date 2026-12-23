// Vystorm website handover for Node.js (18+). No dependencies. MIT.
// verifyHandover() opens the ?vystorm= token offline; exchangeHandover() asks the Minecraft server instead.
import * as crypto from 'node:crypto';
import { readFileSync, writeFileSync, renameSync, existsSync } from 'node:fs';

const SALT = Buffer.from('vystorm-site-v1', 'ascii');
const SKEW = 30;

function fail(code, message = code) {
  const e = new Error(`Vystorm handover rejected: ${message}`);
  e.code = code;
  return e;
}

function b64(text) {
  if (typeof text !== 'string' || !/^[A-Za-z0-9_-]*$/.test(text)) throw fail('malformed');
  return Buffer.from(text, 'base64url');
}

function secretBytes(secret) {
  return Buffer.isBuffer(secret) ? secret : Buffer.from(String(secret).trim(), 'base64url');
}

/** True when this Node can open mode q tokens (ML-KEM-768, Node 24.7+). */
export function pqSupported() {
  if (typeof crypto.decapsulate !== 'function') return false;
  try { crypto.generateKeyPairSync('ml-kem-768'); return true; } catch { return false; }
}

/**
 * A new ML-KEM-768 key pair for mode q. Register `publicKey` (base64) on the server with
 * `/vadmin sites kem <id> <publicKey>` and keep `privateKey` (PKCS#8, base64) secret on the website.
 */
export function createKemKeyPair() {
  if (!pqSupported()) throw new Error('createKemKeyPair needs Node with ML-KEM (24.7 or newer)');
  const { publicKey, privateKey } = crypto.generateKeyPairSync('ml-kem-768');
  return {
    publicKey: publicKey.export({ type: 'spki', format: 'der' }).toString('base64'),
    privateKey: privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64'),
  };
}

function aesKey(ikm, siteId) {
  return Buffer.from(crypto.hkdfSync('sha256', ikm, SALT, Buffer.from(siteId, 'utf8'), 32));
}

function decrypt(key, nonce, aad, data) {
  try {
    const d = crypto.createDecipheriv('aes-256-gcm', key, nonce, { authTagLength: 16 });
    d.setAAD(aad);
    d.setAuthTag(data.subarray(data.length - 16));
    return Buffer.concat([d.update(data.subarray(0, data.length - 16)), d.final()]);
  } catch {
    return null;
  }
}

/**
 * Opens a handover token and returns the assertion
 * `{ v, site, server, uuid, name, iat, exp, nonce, claims }`. Throws an Error whose `code` is
 * `expired`, `malformed`, `bad-key`, `wrong-site` or `replayed`.
 *
 * @param {string} token      the `vystorm` query parameter
 * @param {object} options
 * @param {string} options.siteId          the id you used in `/vadmin sites add`
 * @param {string|string[]|Buffer} options.secret  the secret key (base64url); during a rotation pass [new, old]
 * @param {object} options.nonceStore      memoryNonceStore(), fileNonceStore(path) or your own `{ claim(key, until) }`
 * @param {Buffer|crypto.KeyObject} [options.kemPrivateKey]  only for mode q (PKCS#8 DER or a KeyObject)
 * @param {number} [options.now]           unix seconds, for tests
 */
export function verifyHandover(token, { siteId, secret, nonceStore, kemPrivateKey, now = Math.floor(Date.now() / 1000) } = {}) {
  if (!nonceStore || typeof nonceStore.claim !== 'function') throw new TypeError('verifyHandover needs a nonceStore');
  const p = typeof token === 'string' ? token.split('.') : [];
  if (p.length !== 6 || p[0] !== 'vs1' || (p[2] !== 'h' && p[2] !== 'q')) throw fail('malformed');
  if (p[1] !== siteId) throw fail('wrong-site');
  const q = p[2] === 'q';
  if (q === (p[3] === '-')) throw fail('malformed');
  const nonce = b64(p[4]);
  const data = b64(p[5]);
  if (nonce.length !== 12 || data.length < 16) throw fail('malformed');
  let shared = null;
  if (q) {
    if (!kemPrivateKey) throw fail('bad-key', 'mode q token, but no kemPrivateKey given');
    if (!pqSupported()) throw fail('bad-key', 'mode q needs Node with ML-KEM (24.7 or newer) or the online exchange');
    try {
      const key = Buffer.isBuffer(kemPrivateKey) ? crypto.createPrivateKey({ key: kemPrivateKey, format: 'der', type: 'pkcs8' }) : kemPrivateKey;
      shared = crypto.decapsulate(key, b64(p[3]));
    } catch {
      throw fail('bad-key');
    }
  }
  const aad = Buffer.from(p.slice(0, 4).join('.'), 'utf8');
  const secrets = Array.isArray(secret) ? secret : [secret];
  let plain = null;
  for (const s of secrets) {
    if (s == null || s === '') continue;
    const ikm = shared ? Buffer.concat([shared, secretBytes(s)]) : secretBytes(s);
    plain = decrypt(aesKey(ikm, siteId), nonce, aad, data);
    if (plain) break;
  }
  if (!plain) throw fail('bad-key');
  let a;
  try { a = JSON.parse(plain.toString('utf8')); } catch { throw fail('malformed'); }
  if (!a || a.v !== 1 || typeof a.nonce !== 'string' || typeof a.exp !== 'number' || typeof a.iat !== 'number') throw fail('malformed');
  if (a.site !== siteId) throw fail('wrong-site');
  if (now > a.exp + SKEW || a.iat > now + SKEW) throw fail('expired');
  if (!nonceStore.claim(`${a.site}:${a.nonce}`, a.exp + SKEW)) throw fail('replayed');
  return a;
}

/** Used handovers in memory: fine for one process; use fileNonceStore or a database for several. */
export function memoryNonceStore() {
  const used = new Map();
  return {
    claim(key, until) {
      const now = Math.floor(Date.now() / 1000);
      for (const [k, t] of used) if (t < now) used.delete(k);
      if (used.has(key)) return false;
      used.set(key, until);
      return true;
    },
  };
}

/** Used handovers in a JSON file, so a restart does not allow a replay. One process at a time. */
export function fileNonceStore(path) {
  return {
    claim(key, until) {
      let used = {};
      if (existsSync(path)) {
        try { used = JSON.parse(readFileSync(path, 'utf8')); } catch { used = {}; }
      }
      const now = Math.floor(Date.now() / 1000);
      for (const k of Object.keys(used)) if (used[k] < now) delete used[k];
      if (Object.hasOwn(used, key)) return false;
      used[key] = until;
      writeFileSync(`${path}.tmp`, JSON.stringify(used), { mode: 0o600 });
      renameSync(`${path}.tmp`, path);
      return true;
    },
  };
}

/** The `auth` field of an exchange request (HMAC-SHA256 with the secret key). */
export function exchangeAuth(secret, siteId, time, token) {
  return crypto.createHmac('sha256', secretBytes(secret))
    .update(`POST\n/core/sites/exchange\n${siteId}\n${time}\n${token}`, 'utf8').digest('base64url');
}

/** Plain http only to this machine; anything else must be https (the answer signs players in). */
function checkCoreUrl(coreUrl) {
  const u = new URL(String(coreUrl));
  const local = ['localhost', '127.0.0.1', '[::1]'].includes(u.hostname);
  if (u.protocol !== 'https:' && !(u.protocol === 'http:' && local)) throw new Error('coreUrl must be https:// (http only for localhost)');
}

/** The answer's `mac` (HMAC-SHA256 with the secret over the canonical assertion). */
export function responseMac(secret, canonical) {
  return crypto.createHmac('sha256', secretBytes(secret)).update(`vystorm-exchange-response\n${canonical}`, 'utf8').digest('base64url');
}

/**
 * Asks the Minecraft server who the token belongs to (every mode, also without ML-KEM here). The answer is checked
 * against the secret key; the returned `assertion` is parsed from the checked text. Returns
 * `{ assertion, canonical, signature }`; throws an Error with `code` (`replayed`, `expired`, `wrong-site`, `bad-key`,
 * `unauthorized`, `forged`, `unavailable`).
 *
 * @param {string} token
 * @param {object} options
 * @param {string} options.coreUrl   the server's web address (Core's web.public-url), https:// (http only for localhost)
 * @param {string} options.siteId
 * @param {string|string[]} options.secret  during a rotation pass [new, old]
 * @param {Function} [options.fetch] defaults to the global fetch
 */
export async function exchangeHandover(token, { coreUrl, siteId, secret, now = Math.floor(Date.now() / 1000), fetch: fetchImpl = globalThis.fetch } = {}) {
  checkCoreUrl(coreUrl);
  const secrets = (Array.isArray(secret) ? secret : [secret]).filter((s) => s != null && s !== '');
  const url = `${String(coreUrl).replace(/\/+$/, '')}/core/sites/exchange`;
  const body = JSON.stringify({ site: siteId, time: now, token, auth: exchangeAuth(secrets[0], siteId, now, token) });
  let res;
  try {
    res = await fetchImpl(url, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body });
  } catch (e) {
    throw fail('unavailable', e.message);
  }
  if (res.status !== 200) {
    const code = { 409: 'replayed', 410: 'expired', 403: 'wrong-site', 401: 'unauthorized', 400: 'bad-key' }[res.status] ?? 'unavailable';
    throw fail(code, `server answered ${res.status}`);
  }
  let answer;
  try { answer = await res.json(); } catch { throw fail('forged', 'answer is not JSON'); }
  const canonical = answer?.canonical;
  if (typeof canonical !== 'string' || typeof answer.mac !== 'string') throw fail('forged', 'answer without mac');
  const got = Buffer.from(answer.mac, 'base64url');
  const ok = secrets.some((s) => {
    const want = Buffer.from(responseMac(s, canonical), 'base64url');
    return want.length === got.length && crypto.timingSafeEqual(want, got);
  });
  if (!ok) throw fail('forged', 'answer not made with this site secret');
  let assertion;
  try { assertion = JSON.parse(canonical); } catch { throw fail('forged', 'canonical is not JSON'); }
  if (assertion.site !== siteId) throw fail('wrong-site');
  return { assertion, canonical, signature: answer.signature ?? null };
}

// ---- website commands (Core 0.90.0) ----------------------------------------------------------------------------

/** `key=value` pairs sorted by key, joined with `&` (the values part of the signed text). */
export function canonicalValues(values = {}) {
  return Object.keys(values).sort().map((k) => `${k}=${values[k]}`).join('&');
}

/** The `auth` field of a command request (HMAC-SHA256 with the site secret). */
export function commandAuth(secret, siteId, time, id, command, player, values = {}) {
  const text = `POST\n/core/sites/command\n${siteId}\n${time}\n${id}\n${command}\n${player}\n${canonicalValues(values)}`;
  return crypto.createHmac('sha256', secretBytes(secret)).update(text, 'utf8').digest('base64url');
}

/** The `mac` of a command answer. */
export function commandResponseMac(secret, siteId, id, status) {
  return crypto.createHmac('sha256', secretBytes(secret)).update(`vystorm-command-response\n${siteId}\n${id}\n${status}`, 'utf8').digest('base64url');
}

/**
 * Asks the Minecraft server to run a command template the server admin released for this site
 * (`/vadmin sites commands <site> add <name> <command>`). `values` fill the template's `{name}` places; each value is one
 * word of letters, digits and `_ . : + -`. `id` is your own unique id for this request (an order number); the same id
 * never runs twice. Resolves to `'done'` (ran now) or `'queued'` (runs when the player joins).
 */
export async function runCommand({ coreUrl, siteId, secret, command, player, values = {}, id = crypto.randomUUID(),
  now = Math.floor(Date.now() / 1000), fetch: fetchImpl = globalThis.fetch } = {}) {
  checkCoreUrl(coreUrl);
  values = Object.fromEntries(Object.entries(values).map(([k, v]) => [k, String(v)]));   // signed and sent as the same text
  const secrets = (Array.isArray(secret) ? secret : [secret]).filter((s) => s != null && s !== '');
  const body = JSON.stringify({ site: siteId, time: now, id, command, player, values,
    auth: commandAuth(secrets[0], siteId, now, id, command, player, values) });
  let res;
  try {
    res = await fetchImpl(`${String(coreUrl).replace(/\/+$/, '')}/core/sites/command`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body });
  } catch (e) {
    throw fail('unavailable', e.message);
  }
  let answer = null;
  try { answer = await res.json(); } catch { /* checked below */ }
  if (res.status !== 200) throw fail(answer?.error ?? 'unavailable', `server answered ${res.status}`);
  if (!answer || typeof answer.status !== 'string' || typeof answer.mac !== 'string') throw fail('forged', 'answer without mac');
  const got = Buffer.from(answer.mac, 'base64url');
  const ok = secrets.some((s) => {
    const want = Buffer.from(commandResponseMac(s, siteId, id, answer.status), 'base64url');
    return want.length === got.length && crypto.timingSafeEqual(want, got);
  });
  if (!ok) throw fail('forged', 'answer not made with this site secret');
  return answer.status;
}

