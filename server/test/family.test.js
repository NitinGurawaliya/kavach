import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { once } from 'node:events';
import WebSocket from 'ws';

const dataDir = mkdtempSync(path.join(tmpdir(), 'kavach-test-'));
process.env.PORT = '0';
process.env.DATA_DIR = dataDir;
process.env.KAVACH_LINE_NUMBER = '+15550001111';
process.env.PUBLIC_URL = 'https://kavach.example.com';
// Blank rather than deleted: dotenv would refill deleted keys from a real .env and send real messages.
for (const k of ['SARVAM_API_KEY', 'DEEPGRAM_API_KEY', 'VERTEX_API_KEY', 'VERTEX_SERVICE_ACCOUNT_JSON', 'VERTEX_PROJECT', 'ANTHROPIC_API_KEY', 'TWILIO_ACCOUNT_SID']) process.env[k] = '';
process.env.TWILIO_AUTH_TOKEN = 'test-auth-token';
process.env.ADMIN_KEY = 'test-admin-key';
for (const k of ['SIGNUP_PER_IP_HOUR', 'SIGNUP_PER_NUMBER_DAY', 'SIGNUP_TOTAL_PER_HOUR']) process.env[k] = '1000';

let server, base, wsBase, mod, fake, sim;

before(async () => {
  mod = await import('../src/server.js');
  sim = await import('../src/simulate-full.js');
  server = mod.server;
  if (!server.listening) await once(server, 'listening');
  base = `http://127.0.0.1:${server.address().port}`;
  wsBase = base.replace('http', 'ws');
  fake = sim.makeFakeSttFactory();
  mod._setSttFactory(fake.factory);
});
after(() => server?.close());

const post = async (p, body, token) => {
  const res = await fetch(`${base}${p}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify(body),
  });
  return { status: res.status, body: await res.json() };
};
const register = async (parentPhone, extra = {}) =>
  (await post('/api/families', { childName: 'Asha', childWhatsapp: '+919811111111', parentName: 'Papa', parentPhone, consentAt: new Date().toISOString(), ...extra })).body;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

async function twilio(from) {
  const tw = await sim.openTwilioStream(base, { from });
  await wait(80);
  return tw;
}
const view = async (fam) => (await fetch(`${base}/api/f/${fam.familyId}?k=${fam.viewKey}`)).json();

test('registration stores the family atomically and returns a token, line and view key', async () => {
  const r = await post('/api/families', { childName: 'Asha', childWhatsapp: '98111 11111', parentName: 'Papa', parentPhone: '098000 00001', consentAt: '2026-12-21T00:00:00Z' });
  assert.equal(r.status, 200);
  assert.match(r.body.deviceToken, /^[0-9a-f]{64}$/);
  assert.equal(r.body.kavachLineNumber, '+15550001111');
  assert.match(r.body.dashboardUrl, new RegExp(`/f/${r.body.familyId}\\?k=`));
  const saved = JSON.parse(readFileSync(path.join(dataDir, 'families.json'), 'utf8')).families.find((f) => f.familyId === r.body.familyId);
  assert.equal(saved.parentPhone, '+919800000001');
  assert.equal(saved.childWhatsapp, '+919811111111');
  // consent is required
  assert.equal((await post('/api/families', { parentPhone: '+919800000009', childWhatsapp: '+919811111111' })).status, 400);
  // bad token
  assert.equal((await post('/api/calls/start', {}, 'nope')).status, 401);
  // wrong view key
  assert.equal((await fetch(`${base}/api/f/${r.body.familyId}?k=wrong`)).status, 404);
});

test('pairing by From: the Twilio leg joins the family call started by the app', async () => {
  const fam = await register('+919800000002');
  const { body } = await post('/api/calls/start', { otherNumber: '+917000000001' }, fam.deviceToken);
  const tw = await twilio('+919800000002');
  fake.state.current.emit('final', 'namaste ji');
  await wait(50);
  const call = (await view(fam)).calls.find((c) => c.id === body.callId);
  assert.equal(call.mode, 'audio');
  assert.equal(call.lines[0].text, 'namaste ji');
  assert.ok(call.events.some((e) => /paired by parent phone/.test(e.text)));
  tw.close();
});

test('pairing by recent start: a From that matches no family joins the newest unpaired start', async () => {
  const fam = await register('+919800000003');
  const { body } = await post('/api/calls/start', { otherNumber: '+917000000002' }, fam.deviceToken);
  const tw = await twilio('+14155550000'); // carrier showed a different caller id
  const call = (await view(fam)).calls.find((c) => c.id === body.callId);
  assert.ok(call.events.some((e) => /paired by recent call start/.test(e.text)));
  tw.close();
});

test('unpaired: no family and no recent start -> analysed as "Unpaired call"', async () => {
  await wait(20);
  // Make sure no fresh unpaired starts are left from earlier tests.
  for (const rec of mod.registry.calls.values()) rec.twilio = true;
  const dash = new WebSocket(`${wsBase}/live`);
  const seen = [];
  dash.on('message', (raw) => seen.push(JSON.parse(raw)));
  await new Promise((r) => dash.on('open', r));
  dash.send(JSON.stringify({ type: 'auth', key: 'test-admin-key' }));
  const tw = await twilio('+12025550123');
  await wait(50);
  assert.ok(seen.some((m) => m.session?.label?.startsWith('Unpaired call')));
  tw.close();
  dash.close();
});

test('a stranger who signs up with the same parent number does not get its calls', async () => {
  const fam = await register('+919800000007');
  const stranger = await register('+919800000007');
  await post('/api/calls/start', { otherNumber: '+917000000004' }, fam.deviceToken);
  await post('/api/calls/start', { otherNumber: '+917000000004' }, stranger.deviceToken);
  const tw = await twilio('+919800000007');
  fake.state.current.emit('final', 'private words');
  await wait(50);
  assert.match(JSON.stringify(await view(fam)), /private words/);
  assert.doesNotMatch(JSON.stringify(await view(stranger)), /private words/);
  tw.close();
});

test('an unknown caller ID is not guessed when two families have a call waiting', async () => {
  for (const rec of mod.registry.calls.values()) rec.twilio = true;
  const a = await register('+919800000008');
  const b = await register('+919800000010');
  await post('/api/calls/start', {}, a.deviceToken);
  await post('/api/calls/start', {}, b.deviceToken);
  const tw = await twilio('+14155550001');
  fake.state.current.emit('final', 'whose call');
  await wait(50);
  for (const f of [a, b]) assert.doesNotMatch(JSON.stringify(await view(f)), /whose call/);
  tw.close();
});

test('test call from the setup screen never alerts or cuts', async () => {
  const fam = await register('+919800000004');
  const { body } = await post('/api/calls/start', { test: true }, fam.deviceToken);
  const tw = await twilio('+919800000004');
  fake.state.current.emit('final', 'Aapka OTP bataiye jaldi');
  await wait(80);
  const call = (await view(fam)).calls.find((c) => c.id === body.callId);
  assert.equal(call.label, 'Test call from Papa');
  assert.equal(call.level, 'scam');
  assert.equal(call.cut, null);
  assert.ok(call.alerts.every((a) => a.dryRun));
  assert.equal(call.alerts.length, 0);
  tw.close();
});

test('/app socket gets a caution banner but no cut on caution; signals-only remote app gets cut', async () => {
  const fam = await register('+919800000005');
  const app = new WebSocket(`${wsBase}/app?token=${fam.deviceToken}`);
  const msgs = [];
  app.on('message', (raw) => msgs.push(JSON.parse(raw)));
  await new Promise((r) => app.on('open', r));
  const { body } = await post('/api/calls/start', { otherNumber: '+917000000003' }, fam.deviceToken);

  // Banking app open on a 50-minute call: 20 + 25 = 45 -> caution, never a cut.
  let r = await post('/api/calls/signal', { callId: body.callId, signals: { banking_app_foreground: true, call_duration_min: 50, foreground_app: 'PhonePe' } }, fam.deviceToken);
  assert.equal(r.body.level, 'caution'); // 20 + 25 = 45
  await wait(30);
  assert.ok(msgs.some((m) => m.type === 'risk' && m.level === 'caution' && m.reasonHi));
  assert.ok(!msgs.some((m) => m.type === 'cut'));

  // AnyDesk comes to the front: floor 80 -> scam, and remote app in foreground -> cut.
  r = await post('/api/calls/signal', { callId: body.callId, signals: { remote_app_foreground: true, foreground_app: 'AnyDesk' } }, fam.deviceToken);
  assert.equal(r.body.level, 'scam');
  assert.equal(r.body.cut, true);
  await wait(30);
  const cut = msgs.find((m) => m.type === 'cut');
  assert.ok(cut);
  assert.match(cut.reasonHi, /काट दी गई/);
  const call = (await view(fam)).calls.find((c) => c.id === body.callId);
  assert.equal(call.mode, 'signals-only');
  assert.ok(call.alerts.some((a) => a.kind === 'cut' && /Kavach cut Papa's call/.test(a.body)));
  app.close();
  // A bad token cannot open the app socket.
  const bad = new WebSocket(`${wsBase}/app?token=bad`);
  await new Promise((r) => bad.on('error', r));
});

test('debug log from the phone shows on the family dashboard', async () => {
  const fam = await register('+919800000006');
  const r = await post('/api/debug/log', { entries: [{ t: 1, msg: 'merge: trying kavachCall.conference(scamCall)' }] }, fam.deviceToken);
  assert.equal(r.body.stored, 1);
  const v = await view(fam);
  assert.match(v.debug[0].msg, /conference/);
});

test('full simulated flow: register -> start -> Twilio stream -> scam -> cut to app -> child alert', async () => {
  for (const rec of mod.registry.calls.values()) rec.twilio = true;
  const out = await sim.simulateFullFlow({ base, sttState: fake.state, sample: 'digital-arrest-otp', lineDelayMs: 20 });
  assert.ok(out.cut, 'app received cut');
  assert.ok(out.appMsgs.some((m) => m.type === 'risk' && m.level === 'scam'));
  assert.equal(out.call.cut.evidence.length > 0, true);
  const toChild = out.call.alerts.filter((a) => a.phone === '+919811111111');
  assert.ok(toChild.some((a) => a.kind === 'scam'));
  assert.ok(toChild.some((a) => a.kind === 'cut'));
  assert.ok(out.call.alerts.every((a) => a.dryRun));
});
