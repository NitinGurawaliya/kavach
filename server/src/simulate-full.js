// Full flow without a phone: app registers -> parent answers an unknown caller (calls/start)
// -> Kavach line joins (fake Twilio media stream) -> transcript lines -> scam -> the server
// tells the app to cut -> the child's alert is recorded (dry-run without Twilio keys).
import { EventEmitter } from 'node:events';
import WebSocket from 'ws';
import { loadSample } from './demo.js';

/** A stand-in for Sarvam/Deepgram: the test pushes transcript lines into it. */
export function makeFakeSttFactory() {
  const state = { current: null };
  const factory = () => {
    const e = new EventEmitter();
    e.send = () => {};
    e.close = () => {};
    state.current = e;
    return e;
  };
  return { factory, state };
}

const wait = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * @param {object} o
 * @param {string} o.base http://host:port of a running Kavach server
 * @param {{current: EventEmitter|null}} o.sttState from makeFakeSttFactory
 * @param {string} [o.sample]
 * @param {(line:string)=>void} [o.log]
 * @param {number} [o.lineDelayMs]
 */
export async function simulateFullFlow({ base, sttState, sample = 'bank-otp', log = () => {}, lineDelayMs = 30 }) {
  const wsBase = base.replace(/^http/, 'ws');
  const post = async (path, body, token) => {
    const res = await fetch(`${base}${path}`, {
      method: 'POST',
      headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
      body: JSON.stringify(body),
    });
    const json = await res.json();
    if (!res.ok) throw new Error(`${path} -> ${res.status} ${JSON.stringify(json)}`);
    return json;
  };

  // 1. Setup screen registers the family.
  const reg = await post('/api/families', {
    childName: 'Dhanush', childWhatsapp: '+919811111111', parentName: 'Mummy', parentPhone: '09800000000',
    language: 'hi', consentAt: new Date().toISOString(),
  });
  log(`📱 App registered family ${reg.familyId}; Kavach line ${reg.kavachLineNumber || '(KAVACH_LINE_NUMBER not set)'}`);
  log(`   Child dashboard: ${reg.dashboardUrl}`);

  // 2. Parent answers an unknown number: app opens the live link and reports the call.
  const app = new WebSocket(`${wsBase}/app?token=${reg.deviceToken}`);
  const appMsgs = [];
  app.on('message', (raw) => appMsgs.push(JSON.parse(raw.toString())));
  await new Promise((res, rej) => { app.on('open', res); app.on('error', rej); });
  const { callId } = await post('/api/calls/start', { otherNumber: '+91 70000 12345', startedAt: Date.now() }, reg.deviceToken);
  log(`📞 Mummy answered +917000012345 -> /api/calls/start (call ${callId}); app link open`);

  // 3. The app merges the Kavach line; Twilio opens the media stream from the parent's phone.
  const tw = new WebSocket(`${wsBase}/media`);
  await new Promise((res) => tw.on('open', res));
  tw.send(JSON.stringify({ event: 'connected', protocol: 'Call', version: '1.0.0' }));
  tw.send(JSON.stringify({ event: 'start', start: { streamSid: 'MZsim', callSid: 'CAsim', customParameters: { from: '+919800000000' } } }));
  await wait(100);
  log('🔗 Kavach line merged; Twilio media stream started (paired by parent phone)');
  await post('/api/calls/signal', { callId, signals: { call_duration_min: 1, banking_app_foreground: false } }, reg.deviceToken);

  // 4. The caller talks.
  const lines = loadSample(sample).lines;
  let cut = null;
  for (const line of lines) {
    tw.send(JSON.stringify({ event: 'media', media: { track: 'inbound', payload: Buffer.alloc(160, 0xff).toString('base64') } }));
    sttState.current?.emit('final', line.text);
    await wait(lineDelayMs);
    const risk = [...appMsgs].reverse().find((m) => m.type === 'risk');
    log(`🗣️  ${line.speaker}: ${line.text}${risk ? `   [app banner: ${risk.level} ${risk.risk}%]` : ''}`);
    cut = appMsgs.find((m) => m.type === 'cut');
    if (cut) break;
  }
  for (let i = 0; i < 50 && !cut; i++) {
    await wait(100);
    cut = appMsgs.find((m) => m.type === 'cut');
  }
  if (cut) {
    log(`✂️  Server -> app: CUT. Phone hangs up and says: "${cut.reasonHi}"`);
    await post('/api/calls/end', { callId }, reg.deviceToken);
    tw.send(JSON.stringify({ event: 'stop' }));
  } else {
    log('No cut (call stayed below the near-certain bar).');
  }
  await wait(150);

  // 5. What the child got.
  const view = await (await fetch(`${base}/api/f/${reg.familyId}?k=${reg.viewKey}`)).json();
  const call = view.calls.find((c) => c.id === callId);
  for (const a of call.alerts) log(`💬 ${a.kind} -> ${a.to} (${a.phone}) ${a.dryRun ? '[preview, not sent]' : a.ok ? '[sent]' : `[failed ${a.error}]`}\n${a.body.replace(/^/gm, '     ')}`);
  app.close();
  tw.close();
  return { reg, callId, appMsgs, cut, call };
}
