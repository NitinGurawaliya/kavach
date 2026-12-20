import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import WebSocket from 'ws';
import { once } from 'node:events';

process.env.PORT = '0';
process.env.PUBLIC_URL = 'https://kavach.example.com';
let server;
let base;

before(async () => {
  const mod = await import('../src/server.js');
  server = mod.server;
  if (!server.listening) await once(server, 'listening');
  base = `http://127.0.0.1:${server.address().port}`;
});

after(() => server?.close());

test('Twilio voice webhook opens a media stream and passes the caller', async () => {
  const res = await fetch(`${base}/voice`, {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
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

  const tw = new WebSocket(`${base.replace('http', 'ws')}/media`);
  await new Promise((r) => tw.on('open', r));
  tw.send(JSON.stringify({ event: 'connected' }));
  tw.send(JSON.stringify({ event: 'start', start: { streamSid: 'MZ1', callSid: 'CA1', customParameters: { from: '+919800000000' } } }));
  tw.send(JSON.stringify({ event: 'media', media: { track: 'inbound', payload: Buffer.alloc(160, 0xff).toString('base64') } }));
  tw.send(JSON.stringify({ event: 'stop' }));
  await new Promise((r) => setTimeout(r, 300));
  tw.close();
  dash.close();
  const ended = seen.find((m) => m.type === 'end' && m.session.label.includes('+919800000000'));
  assert.ok(ended, 'call ended on dashboard');
});
