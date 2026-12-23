// Run: node --test website-sdk/node
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import {
  verifyHandover, memoryNonceStore, fileNonceStore, exchangeAuth, exchangeHandover, createKemKeyPair, pqSupported,
  canonicalValues, commandAuth, commandResponseMac, runCommand,
} from './vystorm-site.mjs';

const vectors = JSON.parse(readFileSync(new URL('../test-vectors.json', import.meta.url), 'utf8'));

function codeOf(fn) {
  try { fn(); } catch (e) { return e.code; }
  return 'no error';
}

test('valid mode h vectors decode to the expected assertion', () => {
  for (const v of vectors.h) {
    const a = verifyHandover(v.token, { siteId: v.site, secret: v.secret, nonceStore: memoryNonceStore(), now: v.now });
    assert.deepEqual(a, JSON.parse(v.assertion), v.name);
  }
});

test('tampered, malformed, expired and wrong-site tokens fail with the right code', () => {
  const v = vectors.h[0];
  const opts = (extra = {}) => ({ siteId: v.site, secret: v.secret, nonceStore: memoryNonceStore(), now: v.now, ...extra });
  const parts = v.token.split('.');
  const last = parts[5];
  parts[5] = last.slice(0, 5) + (last[5] === 'A' ? 'B' : 'A') + last.slice(6);
  assert.equal(codeOf(() => verifyHandover(parts.join('.'), opts())), 'bad-key');
  assert.equal(codeOf(() => verifyHandover('nonsense', opts())), 'malformed');
  assert.equal(codeOf(() => verifyHandover(v.token.replace('.h.', '.x.'), opts())), 'malformed');
  const exp = JSON.parse(v.assertion).exp;
  assert.equal(codeOf(() => verifyHandover(v.token, opts({ now: exp + 31 }))), 'expired');
  assert.doesNotThrow(() => verifyHandover(v.token, opts({ now: exp + 30 })));
  assert.equal(codeOf(() => verifyHandover(v.token, opts({ siteId: 'other' }))), 'wrong-site');
  const otherSecret = Buffer.alloc(32, 9).toString('base64url');
  assert.equal(codeOf(() => verifyHandover(v.token, opts({ secret: otherSecret }))), 'bad-key');
});

test('the previous secret still works when given next to the new one (rotation)', () => {
  const v = vectors.h[0];
  const newSecret = Buffer.alloc(32, 9).toString('base64url');
  const a = verifyHandover(v.token, { siteId: v.site, secret: [newSecret, v.secret], nonceStore: memoryNonceStore(), now: v.now });
  assert.equal(a.name, 'Esoren_Test');
});

test('the same token twice is replayed', () => {
  const v = vectors.h[1];
  const store = memoryNonceStore();
  verifyHandover(v.token, { siteId: v.site, secret: v.secret, nonceStore: store, now: v.now });
  assert.equal(codeOf(() => verifyHandover(v.token, { siteId: v.site, secret: v.secret, nonceStore: store, now: v.now })), 'replayed');
});

test('file nonce store keeps used handovers across restarts', () => {
  const v = vectors.h[0];
  const file = join(mkdtempSync(join(tmpdir(), 'vystorm-site-')), 'nonces.json');
  verifyHandover(v.token, { siteId: v.site, secret: v.secret, nonceStore: fileNonceStore(file), now: v.now });
  assert.equal(codeOf(() => verifyHandover(v.token, { siteId: v.site, secret: v.secret, nonceStore: fileNonceStore(file), now: v.now })), 'replayed');
});

test('a nonce store is required', () => {
  const v = vectors.h[0];
  assert.throws(() => verifyHandover(v.token, { siteId: v.site, secret: v.secret, now: v.now }), /nonceStore/);
});

test('exchange auth matches Core', () => {
  const e = vectors.exchange;
  assert.equal(exchangeAuth(e.secret, e.site, e.time, e.token), e.auth);
});

test('exchangeHandover posts site, time, token and auth and returns the checked assertion', async () => {
  const e = vectors.exchange;
  let sent;
  const answer = { assertion: JSON.parse(e.canonical), canonical: e.canonical, mac: e.responseMac, signature: null };
  const fakeFetch = async (url, init) => { sent = { url, init }; return { status: 200, json: async () => answer }; };
  const r = await exchangeHandover(e.token, { coreUrl: 'https://mc.example.net/', siteId: e.site, secret: e.secret, now: e.time, fetch: fakeFetch });
  assert.equal(sent.url, 'https://mc.example.net/core/sites/exchange');
  assert.deepEqual(JSON.parse(sent.init.body), { site: e.site, time: e.time, token: e.token, auth: e.auth });
  assert.deepEqual(r.assertion, JSON.parse(e.canonical));
  const refused = async () => ({ status: 409, json: async () => ({ error: 'used' }) });
  await assert.rejects(exchangeHandover(e.token, { coreUrl: 'https://mc.example.net', siteId: e.site, secret: e.secret, fetch: refused }),
    (err) => err.code === 'replayed');
});

test('exchangeHandover refuses forged answers and plain http to other hosts', async () => {
  const e = vectors.exchange;
  const forgedCanonical = e.canonical.replace('Esoren_Test', 'Admin');
  const forged = async () => ({ status: 200, json: async () => ({ assertion: JSON.parse(forgedCanonical), canonical: forgedCanonical, mac: e.responseMac }) });
  await assert.rejects(exchangeHandover(e.token, { coreUrl: 'https://mc.example.net', siteId: e.site, secret: e.secret, fetch: forged }),
    (err) => err.code === 'forged');
  const noMac = async () => ({ status: 200, json: async () => ({ assertion: { name: 'Admin' }, canonical: '{}', signature: null }) });
  await assert.rejects(exchangeHandover(e.token, { coreUrl: 'https://mc.example.net', siteId: e.site, secret: e.secret, fetch: noMac }),
    (err) => err.code === 'forged');
  const ok = async () => ({ status: 200, json: async () => ({ canonical: e.canonical, mac: e.responseMac }) });
  await assert.rejects(exchangeHandover(e.token, { coreUrl: 'https://mc.example.net', siteId: 'other', secret: e.secret, fetch: ok }),
    (err) => err.code === 'forged' || err.code === 'wrong-site');
  await assert.rejects(exchangeHandover(e.token, { coreUrl: 'http://mc.example.net:8190', siteId: e.site, secret: e.secret, fetch: ok }),
    /https/);
  await assert.doesNotReject(exchangeHandover(e.token, { coreUrl: 'http://127.0.0.1:8190', siteId: e.site, secret: e.secret, fetch: ok }));
});

test('mode q vector', (t) => {
  if (!pqSupported()) {
    assert.throws(() => createKemKeyPair(), /needs Node with ML-KEM/);
    t.skip(`this Node (${process.version}) has no ML-KEM; mode q needs Node 24.7 or newer`);
    return;
  }
  const q = vectors.q;
  const kemPrivateKey = Buffer.from(q.kemPrivateKeyPkcs8, 'base64url');
  const a = verifyHandover(q.token, { siteId: q.site, secret: q.secret, kemPrivateKey, nonceStore: memoryNonceStore(), now: q.now });
  assert.deepEqual(a, JSON.parse(q.assertion));
  assert.equal(codeOf(() => verifyHandover(q.token, { siteId: q.site, secret: q.secret, nonceStore: memoryNonceStore(), now: q.now })), 'bad-key');
});

test('command auth and answer mac match Core', () => {
  const c = vectors.command;
  assert.equal(canonicalValues(c.values), c.canonicalValues);
  assert.equal(commandAuth(c.secret, c.site, c.time, c.id, c.command, c.player, c.values), c.auth);
  assert.equal(commandResponseMac(c.secret, c.site, c.id, c.status), c.responseMac);
});

test('runCommand posts the signed request and accepts only an answer made with the secret', async () => {
  const c = vectors.command;
  let sent;
  const fetch = async (url, init) => {
    sent = { url, body: JSON.parse(init.body) };
    return { status: 200, json: async () => ({ status: 'done', id: c.id, mac: commandResponseMac(c.secret, c.site, c.id, 'done') }) };
  };
  const status = await runCommand({ coreUrl: 'http://localhost:8190/', siteId: c.site, secret: c.secret, command: c.command,
    player: c.player, values: c.values, id: c.id, now: c.time, fetch });
  assert.equal(status, 'done');
  assert.equal(sent.url, 'http://localhost:8190/core/sites/command');
  assert.equal(sent.body.auth, c.auth);
  const forged = async () => ({ status: 200, json: async () => ({ status: 'done', mac: 'AAAA' }) });
  await assert.rejects(runCommand({ coreUrl: 'http://localhost:8190', siteId: c.site, secret: c.secret, command: c.command,
    player: c.player, values: c.values, id: c.id, now: c.time, fetch: forged }), (e) => e.code === 'forged');
  const refused = async () => ({ status: 422, json: async () => ({ error: 'bad-value' }) });
  await assert.rejects(runCommand({ coreUrl: 'http://localhost:8190', siteId: c.site, secret: c.secret, command: c.command,
    player: c.player, values: c.values, fetch: refused }), (e) => e.code === 'bad-value');
  await assert.rejects(runCommand({ coreUrl: 'http://shop.example.net', siteId: c.site, secret: c.secret, command: c.command, player: c.player, fetch }));
});

