import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import WebSocket from 'ws';
import { once } from 'node:events';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

process.env.PORT = '0';
process.env.PUBLIC_URL = 'https://kavach.example.com';
process.env.DATA_DIR = mkdtempSync(path.join(tmpdir(), 'kavach-test-'));
// Blank, so a real .env can never make the tests call paid services.
for (const k of ['SARVAM_API_KEY', 'DEEPGRAM_API_KEY', 'VERTEX_API_KEY', 'VERTEX_SERVICE_ACCOUNT_JSON', 'VERTEX_PROJECT', 'ANTHROPIC_API_KEY', 'TWILIO_ACCOUNT_SID']) process.env[k] = '';
process.env.TWILIO_AUTH_TOKEN = 'test-auth-token';
process.env.ADMIN_KEY = 'test-admin-key';
process.env.SIGNUP_PER_NUMBER_DAY = '2';
let server;
let base;
let openTwilioStream;
let twilioSignature;

before(async () => {
  const mod = await import('../src/server.js');
  server = mod.server;
  ({ openTwilioStream } = await import('../src/simulate-full.js'));
  ({ twilioSignature } = await import('../src/security.js'));
  if (!server.listening) await once(server, 'listening');
  base = `http://127.0.0.1:${server.address().port}`;
});

after(() => server?.close());

test('Twilio voice webhook opens a media stream and passes the caller', async () => {
  const res = await fetch(`${base}/voice`, {
    method: 'POST',
    headers: {
      'content-type': 'application/x-www-form-urlencoded',
      'x-twilio-signature': twilioSignature('test-auth-token', 'https://kavach.example.com/voice', { From: '+919800000000' }),
    },
    body: 'From=%2B919800000000',
  });
  const xml = await res.text();
  assert.match(xml, /<Connect>\s*<Stream url="wss:\/\/kavach\.example\.com\/media">/);
  assert.match(xml, /name="from" value="\+919800000000"/);
});

test('status reports which parts are switched on', async () => {
  const s = await (await fetch(`${base}/api/status`)).json();
  assert.equal(typeof s.speechToText, 'boolean');
  assert.ok(s.thresholds.scam > s.thresholds.caution);
});

test('a dashboard sees a demo call reach scam level', async () => {
  const ws = new WebSocket(`${base.replace('http', 'ws')}/live`);
  const levels = [];
  const done = new Promise((resolve) => {
    ws.on('message', (raw) => {
      const msg = JSON.parse(raw);
      if (msg.type === 'level') levels.push(msg.level);
      if (msg.type === 'end' && msg.session.label.includes('KYC')) resolve();
    });
  });
  await new Promise((r) => ws.on('open', r));
  // Speed up the demo by stubbing timers is overkill; bank-otp takes ~13s at real pace.
  const res = await fetch(`${base}/api/demo/bank-otp`, { method: 'POST' });
  assert.equal(res.status, 200);
  await done;
  ws.close();
  assert.ok(levels.includes('scam'));
});

test('Twilio media stream: start, media and stop create and close a call', async () => {
  const dash = new WebSocket(`${base.replace('http', 'ws')}/live`);
  const seen = [];
  dash.on('message', (raw) => seen.push(JSON.parse(raw)));
  await new Promise((r) => dash.on('open', r));

  dash.send(JSON.stringify({ type: 'auth', key: 'test-admin-key' }));
  const tw = await openTwilioStream(base, { from: '+919800000000' });
  tw.send(JSON.stringify({ event: 'media', media: { track: 'inbound', payload: Buffer.alloc(160, 0xff).toString('base64') } }));
  tw.send(JSON.stringify({ event: 'stop' }));
  await new Promise((r) => setTimeout(r, 300));
  tw.close();
  dash.close();
  const ended = seen.find((m) => m.type === 'end' && m.session.label.includes('+919800000000'));
  assert.ok(ended, 'call ended on dashboard');
});

test('signature matches the worked example in the Twilio docs', () => {
  const params = { CallSid: 'CA1234567890ABCDE', Caller: '+14158675310', Digits: '1234', From: '+14158675310', To: '+18005551212' };
  assert.equal(twilioSignature('12345', 'https://example.com/myapp.php?foo=1&bar=2', params), 'L/OH5YylLD5NRKLltdqwSvS0BnU=');
});

test('/voice and /whatsapp/incoming reject requests not signed by Twilio', async () => {
  for (const p of ['/voice', '/whatsapp/incoming']) {
    assert.equal((await fetch(base + p, { method: 'POST' })).status, 403);
    assert.equal((await fetch(base + p, { method: 'POST', headers: { 'x-twilio-signature': 'forged' } })).status, 403);
  }
});

test('/media closes a stream without a valid token, and a token works once', async () => {
  const { issueStreamToken, redeemStreamToken } = await import('../src/security.js');
  const token = issueStreamToken({ from: '+1', callSid: 'CA9' });
  assert.equal(redeemStreamToken(token, 'CA-other'), null);
  assert.equal(redeemStreamToken(token, 'CA9').from, '+1');
  assert.equal(redeemStreamToken(token, 'CA9'), null);

  const tw = new WebSocket(`${base.replace('http', 'ws')}/media`);
  await once(tw, 'open');
  tw.send(JSON.stringify({ event: 'start', start: { streamSid: 'MZ', callSid: 'CA9', customParameters: { from: '+919800000000', token } } }));
  const [code] = await once(tw, 'close');
  assert.equal(code, 1008);
});

test('/live without the admin key shows no real calls; a wrong key is refused', async () => {
  const dash = new WebSocket(`${base.replace('http', 'ws')}/live`);
  const seen = [];
  dash.on('message', (raw) => seen.push(JSON.parse(raw)));
  await once(dash, 'open');
  const tw = await openTwilioStream(base, { from: '+919800000077' });
  await new Promise((r) => setTimeout(r, 200));
  tw.close();
  await new Promise((r) => setTimeout(r, 100));
  assert.ok(seen.length >= 1);
  assert.ok(seen.every((m) => m.type === 'snapshot' && m.sessions.every((s) => s.source === 'demo')));
  dash.send(JSON.stringify({ type: 'auth', key: 'wrong' }));
  const [code] = await once(dash, 'close');
  assert.equal(code, 1008);
});

test('real demo alerts need the admin key', async () => {
  assert.equal((await fetch(`${base}/api/demo/bank-otp?alerts=1`, { method: 'POST' })).status, 403);
});

test('sign-up is limited per alert number, however the number is written', async () => {
  const signUp = (childWhatsapp) =>
    fetch(`${base}/api/families`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ parentPhone: '+919800000099', childWhatsapp, consentAt: '2026-12-25' }),
    }).then((r) => r.status);
  assert.equal(await signUp('+919811111199'), 200);
  assert.equal(await signUp('98111 11199'), 200);
  assert.equal(await signUp('098111 11199'), 429);
  assert.equal(await signUp('+919811111198'), 200);
});
