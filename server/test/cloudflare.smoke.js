// npm run cf:test: runs the Cloudflare version locally (wrangler dev) and plays the whole flow
// against it, with a fake Sarvam server. Not part of `npm test` because it downloads wrangler.
import assert from 'node:assert/strict';
import { spawn, execSync } from 'node:child_process';
import { generateKeyPairSync, createVerify } from 'node:crypto';
import { createServer as createHttpServer } from 'node:http';
import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { once } from 'node:events';
import { createServer } from 'node:net';
import WebSocket, { WebSocketServer } from 'ws';

process.env.PUBLIC_URL = '';
process.env.TWILIO_AUTH_TOKEN = 'test-auth-token';
const { simulateFullFlow, openTwilioStream } = await import('../src/simulate-full.js');

const probe = createServer().listen(0, '127.0.0.1');
await once(probe, 'listening');
const PORT = probe.address().port; // a free one
probe.close();
const base = `http://127.0.0.1:${PORT}`;
const dir = mkdtempSync(path.join(tmpdir(), 'kavach-cf-'));

// Fake Sarvam: records what the server sends; the test pushes transcripts.
const stt = new WebSocketServer({ port: 0, host: '127.0.0.1' });
await once(stt, 'listening');
const heard = { audio: 0, key: null };
const sttState = { current: null };
stt.on('connection', (ws, req) => {
  heard.key = req.headers['api-subscription-key'];
  ws.on('message', (raw) => {
    if (JSON.parse(raw).event === 'audio_input') heard.audio++;
  });
  sttState.current = { emit: (_kind, text) => ws.send(JSON.stringify({ event: 'transcript.final', text })) };
});

// Fake Google: checks the signed sign-in, then answers as the AI judge.
const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const verdict = readFileSync(new URL('./fixtures/vertex-response.json', import.meta.url));
const dialled = [];
const google = createHttpServer(async (req, res) => {
  let body = '';
  for await (const chunk of req) body += chunk;
  res.setHeader('content-type', 'application/json');
  if (req.url.startsWith('/2010-04-01/')) {
    dialled.push(new URLSearchParams(body)); // fake Twilio
    res.end(JSON.stringify({ sid: 'CA1' }));
  } else if (req.url === '/token') {
    const [h, c, sig] = new URLSearchParams(body).get('assertion').split('.');
    const valid = createVerify('RSA-SHA256').update(`${h}.${c}`).verify(publicKey, sig, 'base64url');
    res.statusCode = valid ? 200 : 401;
    res.end(JSON.stringify(valid ? { access_token: 'tok', expires_in: 3600 } : { error: 'bad signature' }));
  } else {
    res.statusCode = req.headers.authorization === 'Bearer tok' ? 200 : 401;
    res.end(verdict);
  }
}).listen(0, '127.0.0.1');
await once(google, 'listening');
const googleUrl = `http://127.0.0.1:${google.address().port}`;
const serviceAccount = JSON.stringify({
  project_id: 'p1', client_email: 'k@p1.iam', token_uri: `${googleUrl}/token`,
  private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }),
});

// An explicit env file, so a real .env is never read and nothing real is ever sent.
const envFile = path.join(dir, 'test.env');
writeFileSync(envFile, [
  'TWILIO_AUTH_TOKEN=test-auth-token', 'TWILIO_ACCOUNT_SID=ACtest', 'TWILIO_FROM=', `TWILIO_API_URL=${googleUrl}`, 'ADMIN_KEY=test-admin-key', 'VERTEX_API_KEY=',
  'KAVACH_LINE_NUMBER=+15550001111', 'STT_PROVIDER=sarvam', 'SIGNUP_PER_NUMBER_DAY=3', 'SARVAM_API_KEY=fake-key', `VERTEX_SERVICE_ACCOUNT_JSON='${serviceAccount}'`, `VERTEX_URL=${googleUrl}`, `SARVAM_URL=ws://127.0.0.1:${stt.address().port}/ws`,
].join('\n'));

let child;
let output = '';
async function start() {
  child = spawn(`npx --yes wrangler@4.177.0 dev --ip 127.0.0.1 --port ${PORT} --persist-to "${dir}" --env-file "${envFile}"`, {
    shell: true, detached: process.platform !== 'win32', env: { ...process.env, WRANGLER_SEND_METRICS: 'false', CI: '1' },
  });
  for (const s of [child.stdout, child.stderr]) s.on('data', (d) => { output += d; });
  for (let i = 0; i < 90 && child.exitCode === null; i++) {
    if (await fetch(`${base}/api/status`).then((r) => r.ok, () => false)) return;
    await wait(500);
  }
  throw new Error('wrangler dev did not start');
}
async function stop() {
  if (!child || child.exitCode !== null) return;
  const gone = once(child, 'exit');
  if (process.platform === 'win32') execSync(`taskkill /pid ${child.pid} /T /F`, { stdio: 'ignore' });
  else process.kill(-child.pid, 'SIGTERM');
  await gone;
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const ok = (name) => console.log(`ok - ${name}`);

try {
  await start();
  const status = await (await fetch(`${base}/api/status`)).json();
  assert.deepEqual([status.speechToText, status.aiJudge, status.kavachLine, status.alerts], [true, true, true, 'dry-run']);
  ok('settings reach the server');

  assert.match(await (await fetch(`${base}/`)).text(), /Kavach/);
  assert.match(await (await fetch(`${base}/f/abc?k=1`)).text(), /family\.js/);
  assert.equal((await (await fetch(`${base}/api/samples`)).json()).length, 6);
  ok('pages and samples load');

  assert.equal((await fetch(`${base}/voice`, { method: 'POST' })).status, 403);
  const bad = new WebSocket(`${base.replace('http', 'ws')}/app?token=bad`);
  const [err] = await once(bad, 'error');
  assert.match(err.message, /401/);
  const forged = new WebSocket(`${base.replace('http', 'ws')}/media`);
  await once(forged, 'open');
  forged.send(JSON.stringify({ event: 'start', start: { callSid: 'x', customParameters: { token: 'x' } } }));
  assert.equal((await once(forged, 'close'))[0], 1008);
  ok('unsigned calls, bad tokens and forged streams are refused');

  const live = new WebSocket(`${base.replace('http', 'ws')}/live`);
  const seen = [];
  live.on('message', (raw) => seen.push(JSON.parse(raw)));
  await once(live, 'open');
  const out = await simulateFullFlow({ base, sttState, sample: 'digital-arrest-otp', lineDelayMs: 150 });
  assert.ok(out.cut, 'app received the cut');
  assert.ok(out.reg.dashboardUrl.startsWith(`${base}/f/`));
  assert.equal(out.call.mode, 'audio');
  assert.ok(out.call.lines.length >= 4);
  assert.ok(out.call.alerts.length && out.call.alerts.every((a) => a.dryRun));
  assert.equal(heard.key, 'fake-key');
  ok('full flow: sign-up, signed call, Sarvam connection, scam, cut, alerts');
  assert.ok(seen.every((m) => m.type === 'snapshot' && !m.sessions.length));
  live.send(JSON.stringify({ type: 'auth', key: 'test-admin-key' }));
  await wait(200);
  assert.ok(seen.at(-1).admin && seen.at(-1).sessions.length);
  live.close();
  ok('live feed is private without the admin key');

  const app = (route, body) => fetch(`${base}${route}`, {
    method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${out.reg.deviceToken}` }, body: JSON.stringify(body),
  });
  const { callId } = await (await app('/api/calls/start', {})).json();
  assert.equal((await app('/api/calls/join', { callId })).status, 200);
  await app('/api/calls/end', { callId });
  await wait(300);
  assert.deepEqual([dialled[0].get('To'), dialled[0].get('TimeLimit'), dialled[0].get('Url')], ['+919800000000', '180', `${base}/voice/join?call=${callId}`]);
  assert.equal(dialled[1].get('Status'), 'completed');
  ok('Kavach calls the phone and hangs up when the call ends');

  const tw = await openTwilioStream(base, { from: '+919800000000' });
  heard.audio = 0;
  for (let i = 0; i < 50; i++) tw.send(JSON.stringify({ event: 'media', media: { payload: Buffer.alloc(160, 0xff).toString('base64') } }));
  await wait(500);
  assert.ok(heard.audio >= 3, `audio chunks: ${heard.audio}`);
  sttState.current.emit('final', 'namaste ji, main aapse kal ke baare mein baat karna chahta tha, sab log kaise hain ghar par, mausam bhi bahut accha hai aaj');
  await wait(2500);
  const judged = await (await fetch(`${base}/api/f/${out.reg.familyId}?k=${out.reg.viewKey}`)).json();
  assert.deepEqual([judged.calls[0].aiRisk, judged.calls[0].aiError], [91, null]);
  ok('AI judge signs in with a service-account JSON');
  tw.close();
  ok('call audio is forwarded to speech-to-text');

  const signUp = () => fetch(`${base}/api/families`, {
    method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ parentPhone: '+919800000055', childWhatsapp: '+919811111155', consentAt: 'now' }),
  }).then((r) => r.status);
  assert.deepEqual([await signUp(), await signUp(), await signUp()], [200, 200, 200]);

  await stop();
  await start();
  const view = await (await fetch(`${base}/api/f/${out.reg.familyId}?k=${out.reg.viewKey}`)).json();
  assert.equal(view.family?.parentName, 'Mummy');
  assert.equal(await signUp(), 429);
  assert.deepEqual(view.calls, []);
  ok('after a restart: families and sign-up limits are kept, transcripts are gone');
} catch (err) {
  console.error(output.slice(-4000));
  console.error('FAILED:', err);
  process.exitCode = 1;
} finally {
  await stop();
  google.close();
  stt.close();
  for (const c of stt.clients) c.terminate();
}
