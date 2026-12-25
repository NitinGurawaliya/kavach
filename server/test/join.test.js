// Kavach calling the parent's phone, against a fake Twilio API.
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { once } from 'node:events';
import WebSocket from 'ws';

const calls = [];
let reply = () => [201, { sid: `CA${calls.length}` }];
const api = createServer(async (req, res) => {
  let body = '';
  for await (const c of req) body += c;
  const [status, json] = reply();
  calls.push({ url: req.url, auth: req.headers.authorization, ...Object.fromEntries(new URLSearchParams(body)) });
  res.writeHead(status, { 'content-type': 'application/json' }).end(JSON.stringify(json));
}).listen(0, '127.0.0.1');
await once(api, 'listening');

const PUBLIC = 'https://kavach.example.com';
Object.assign(process.env, {
  PORT: '0', DATA_DIR: mkdtempSync(path.join(tmpdir(), 'kavach-test-')), PUBLIC_URL: PUBLIC, KAVACH_LINE_NUMBER: '+15550001111',
  TWILIO_ACCOUNT_SID: 'ACtest', TWILIO_AUTH_TOKEN: 'test-auth-token', TWILIO_API_URL: `http://127.0.0.1:${api.address().port}`,
  ADMIN_KEY: 'test-admin-key', JOIN_MAX_SECONDS: '180', JOIN_PER_NUMBER_DAY: '2', JOIN_TOTAL_PER_DAY: '100', JOIN_PREFIXES: '+91',
  SIGNUP_PER_IP_HOUR: '1000', SIGNUP_PER_NUMBER_DAY: '1000', SIGNUP_TOTAL_PER_HOUR: '1000',
});
// Blank: no paid services, and no alerts (TWILIO_FROM).
for (const k of ['TWILIO_FROM', 'SARVAM_API_KEY', 'DEEPGRAM_API_KEY', 'VERTEX_API_KEY', 'VERTEX_SERVICE_ACCOUNT_JSON', 'VERTEX_PROJECT', 'ANTHROPIC_API_KEY']) process.env[k] = '';

let server, base, sign;
before(async () => {
  const mod = await import('../src/server.js');
  server = mod.server;
  sign = (await import('../src/security.js')).twilioSignature;
  if (!server.listening) await once(server, 'listening');
  base = `http://127.0.0.1:${server.address().port}`;
});
after(() => { server?.close(); api.close(); });

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const post = async (p, body, token) => {
  const res = await fetch(base + p, {
    method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${token}` }, body: JSON.stringify(body),
  });
  return { status: res.status, body: await res.json() };
};
const register = async (parentPhone) => (await post('/api/families', { childWhatsapp: '+919811111111', parentPhone, consentAt: 'now' })).body;
const startCall = async (fam) => (await post('/api/calls/start', { otherNumber: '+917000000001' }, fam.deviceToken)).body.callId;
const answered = async (url, to) => {
  const u = new URL(url);
  const body = { To: to, From: '+15550001111', CallSid: 'CAx' };
  const res = await fetch(base + u.pathname + u.search, {
    method: 'POST', headers: { 'x-twilio-signature': sign('test-auth-token', url, body) }, body: new URLSearchParams(body),
  });
  return res.text();
};

test('Kavach calls the parent, the audio joins that call, and ending it hangs up', async () => {
  const fam = await register('+919800000021');
  const app = new WebSocket(`${base.replace('http', 'ws')}/app?token=${fam.deviceToken}`);
  const msgs = [];
  app.on('message', (raw) => msgs.push(JSON.parse(raw)));
  await once(app, 'open');
  const callId = await startCall(fam);
  calls.length = 0;
  assert.deepEqual((await post('/api/calls/join', { callId }, fam.deviceToken)).body, { calling: true, maxSeconds: 180 });
  const c = calls[0];
  assert.equal(c.url, '/2010-04-01/Accounts/ACtest/Calls.json');
  assert.equal(c.auth, 'Basic ' + Buffer.from('ACtest:test-auth-token').toString('base64'));
  assert.deepEqual([c.To, c.From, c.TimeLimit], ['+919800000021', '+15550001111', '180']);
  assert.equal(c.Url, `${PUBLIC}/voice/join?call=${callId}`);
  assert.equal(c.StatusCallback, `${PUBLIC}/voice/status?call=${callId}`);
  const status = { CallSid: 'CAx', CallStatus: 'busy', SipResponseCode: '486' };
  const report = (signature) => fetch(`${base}/voice/status?call=${callId}`, {
    method: 'POST', headers: { 'x-twilio-signature': signature }, body: new URLSearchParams(status),
  });
  assert.equal((await report('forged')).status, 403);
  assert.equal((await report(sign('test-auth-token', c.StatusCallback, status))).status, 204);

  const token = /name="token" value="([^"]+)"/.exec(await answered(c.Url, c.To))[1];
  const tw = new WebSocket(`${base.replace('http', 'ws')}/media`);
  await once(tw, 'open');
  assert.ok(!msgs.some((m) => m.type === 'joined'));
  tw.send(JSON.stringify({ event: 'start', start: { streamSid: 'MZ', callSid: 'CAx', customParameters: { token } } }));
  await wait(80);
  assert.ok(msgs.some((m) => m.type === 'joined' && m.callId === callId));
  const view = await (await fetch(`${base}/api/f/${fam.familyId}?k=${fam.viewKey}`)).json();
  assert.equal(view.calls.length, 1);
  assert.equal((await post('/api/calls/join', { callId }, fam.deviceToken)).status, 409, 'already listening');
  assert.equal(view.calls[0].mode, 'audio');
  assert.ok(view.calls[0].events.some((e) => /busy, SIP 486/.test(e.text)));

  await post('/api/calls/end', { callId }, fam.deviceToken);
  await wait(50);
  assert.equal(calls.at(-1).Status, 'completed');
  assert.match(calls.at(-1).url, /\/Calls\/CA\d+\.json$/);
  assert.match(await answered(c.Url, c.To), /<Hangup\/>/, 'answered after the call ended');
  tw.close();
  app.close();
});

test('nobody can make Kavach call without a live protected call of their own', async () => {
  const a = await register('+919800000022');
  const b = await register('+919800000023');
  const callId = await startCall(a);
  calls.length = 0;
  assert.equal((await post('/api/calls/join', { callId }, 'bad')).status, 401);
  assert.equal((await post('/api/calls/join', { callId }, b.deviceToken)).status, 404);
  assert.equal((await post('/api/calls/join', {}, a.deviceToken)).status, 404);
  await post('/api/calls/end', { callId }, a.deviceToken);
  assert.equal((await post('/api/calls/join', { callId }, a.deviceToken)).status, 404);
  assert.equal((await fetch(`${base}/voice/join?call=${callId}`, { method: 'POST' })).status, 403);
  assert.equal(calls.length, 0);
});

test('a call that did not arrive is tried again, at most 3 times and never two at once', async () => {
  const fam = await register('+919800000026');
  const callId = await startCall(fam);
  calls.length = 0;
  const statuses = [];
  for (let i = 0; i < 4; i++) statuses.push((await post('/api/calls/join', { callId }, fam.deviceToken)).status);
  assert.deepEqual(statuses, [200, 200, 200, 429]);
  assert.deepEqual(calls.map((c) => c.Status || 'dial'), ['dial', 'completed', 'dial', 'completed', 'dial']);
  // The three tries used up one of the two calls allowed per day.
  assert.equal((await post('/api/calls/join', { callId: await startCall(fam) }, fam.deviceToken)).status, 200);
});

test('phone logs need the admin key', async () => {
  const fam = await register('+919800000027');
  await post('/api/debug/log', { entries: [{ t: 1, msg: 'merge failed' }] }, fam.deviceToken);
  const get = (key) => fetch(`${base}/api/admin/logs`, { headers: { authorization: `Bearer ${key}` } });
  assert.equal((await get('wrong')).status, 403);
  assert.equal((await get(fam.deviceToken)).status, 403);
  assert.match((await (await get('test-admin-key')).json())[fam.familyId][0].msg, /merge failed/);
});

test('foreign numbers and too many calls a day are refused', async () => {
  const us = await register('+12025550123');
  assert.equal((await post('/api/calls/join', { callId: await startCall(us) }, us.deviceToken)).status, 403);
  const fam = await register('+919800000024');
  const statuses = [];
  for (let i = 0; i < 3; i++) statuses.push((await post('/api/calls/join', { callId: await startCall(fam) }, fam.deviceToken)).status);
  assert.deepEqual(statuses, [200, 200, 429]);
});

test("Twilio's reason for refusing reaches the app", async () => {
  const fam = await register('+919800000025');
  const old = reply;
  reply = () => [400, { code: 21219, message: 'The number is unverified' }];
  const r = await post('/api/calls/join', { callId: await startCall(fam) }, fam.deviceToken);
  reply = old;
  assert.equal(r.status, 502);
  assert.match(r.body.error, /21219: The number is unverified/);
});
