import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import express from 'express';
import { WebSocketServer } from 'ws';
import { config, features } from './config.js';
import { addDashboard } from './hub.js';
import { handleTwilioStream } from './twilio-media.js';
import { listSamples, runDemo } from './demo.js';
import { FamilyStore, publicFamily } from './store.js';
import { CallRegistry } from './calls.js';
import { addAppSocket, appConnected } from './devices.js';
import { familyContext, sendToFamily, welcomeMessage } from './alerts.js';
import { normalizePhone } from './phone.js';
import { RateLimiter, isAdminRequest, issueStreamToken, requireTwilio } from './security.js';

export const store = new FamilyStore(config.dataDir);
export const registry = new CallRegistry(store);
let sttFactory = null;
/** Tests: replace speech-to-text for Twilio streams with a fake. */
export function _setSttFactory(fn) {
  sttFactory = fn;
}
const PUBLIC_DIR = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'public');

const app = express();
app.set('trust proxy', true); // correct https links behind Render / ngrok
app.use(express.urlencoded({ extended: false }));
app.use(express.json({ limit: '200kb' }));
app.use(express.static(PUBLIC_DIR));

function escapeXml(s) {
  return String(s).replace(/[<>&'"]/g, (c) => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;', "'": '&apos;', '"': '&quot;' })[c]);
}

// Twilio calls this when someone dials (or merges a call into) the Kavach number.
// Kavach stays silent and opens a live audio stream to /media.
app.post('/voice', requireTwilio, (req, res) => {
  const host = config.publicUrl ? new URL(config.publicUrl).host : req.headers.host;
  const from = req.body?.From || '';
  const token = issueStreamToken({ from, callSid: req.body?.CallSid });
  res.type('text/xml').send(
    `<?xml version="1.0" encoding="UTF-8"?>
<Response>
  <Connect>
    <Stream url="wss://${host}/media">
      <Parameter name="from" value="${escapeXml(from)}" />
      <Parameter name="token" value="${token}" />
    </Stream>
  </Connect>
</Response>`,
  );
});

app.get('/api/status', (_req, res) => {
  res.json({
    speechToText: features.stt,
    sttProvider: config.sttProvider,
    aiJudge: features.llm,
    llmProvider: config.llmProvider,
    kavachLine: Boolean(config.kavachLineNumber),
    alerts: features.alerts ? config.twilio.channel : 'dry-run',
    thresholds: config.thresholds,
  });
});

app.get('/api/samples', (_req, res) => res.json(listSamples()));

const demoLimit = new RateLimiter(30, 60_000);

// Anyone may replay a demo (rules only). Real alerts and the paid AI judge need the admin key.
app.post('/api/demo/:id', (req, res) => {
  const admin = isAdminRequest(req);
  const sendAlerts = req.query.alerts === '1';
  if (sendAlerts && !admin) return res.status(403).json({ error: 'sending real alerts needs the admin key' });
  if (!admin) {
    if (!demoLimit.allowed('all')) return res.status(429).json({ error: 'too many demos, try again in a minute' });
    demoLimit.add('all');
  }
  runDemo(req.params.id, { sendAlerts, ...(admin ? {} : { useLlm: false }) }).catch((err) => console.error('demo failed:', err));
  res.json({ started: req.params.id, sendAlerts });
});

// ---------- Kavach app API ----------

function baseUrl(req) {
  return config.publicUrl || `${req.protocol}://${req.headers.host}`;
}

const HOUR = 3_600_000;
const signupLimits = {
  // The IP can be spoofed behind some proxies; the other two limits do not depend on it.
  ip: new RateLimiter(config.signup.perIpHour, HOUR),
  number: new RateLimiter(config.signup.perNumberDay, 24 * HOUR),
  total: new RateLimiter(config.signup.totalPerHour, HOUR),
};

// Setup screen on the parent's phone registers the family.
app.post('/api/families', async (req, res) => {
  const b = req.body || {};
  if (!b.parentPhone || !b.childWhatsapp) return res.status(400).json({ error: 'parentPhone and childWhatsapp are required' });
  if (!b.consentAt) return res.status(400).json({ error: 'parent consent is required' });
  const checks = [
    [signupLimits.ip, req.ip],
    [signupLimits.number, normalizePhone(b.childWhatsapp) || String(b.childWhatsapp)],
    [signupLimits.total, 'all'],
  ];
  if (!checks.every(([limit, key]) => limit.allowed(key))) {
    return res.status(429).json({ error: 'too many sign-ups, try again later' });
  }
  for (const [limit, key] of checks) limit.add(key);
  const fam = store.register(b);
  const dashboardUrl = `${baseUrl(req)}/f/${fam.familyId}?k=${fam.viewKey}`;
  res.json({ familyId: fam.familyId, deviceToken: fam.deviceToken, kavachLineNumber: config.kavachLineNumber, viewKey: fam.viewKey, dashboardUrl });
  const ctx = familyContext(fam);
  sendToFamily(ctx, welcomeMessage(ctx, dashboardUrl), 'welcome')
    .then((r) => console.log(`[family ${fam.familyId}] registered; welcome ${r.map((x) => (x.dryRun ? 'preview' : x.ok ? 'sent' : `failed: ${x.error}`)).join(', ')}`))
    .catch((err) => console.error('welcome failed:', err.message));
});

function auth(req, res, next) {
  const m = /^Bearer\s+(.+)$/i.exec(req.headers.authorization || '');
  const fam = m && store.byToken(m[1].trim());
  if (!fam) return res.status(401).json({ error: 'bad device token' });
  req.family = fam;
  next();
}

app.post('/api/calls/start', auth, (req, res) => res.json(registry.start(req.family, req.body)));

app.post('/api/calls/signal', auth, (req, res) => {
  const snap = registry.signal(req.family, req.body);
  if (!snap) return res.status(404).json({ error: 'no live call' });
  res.json({ risk: snap.risk, level: snap.level, cut: Boolean(snap.cut) });
});

app.post('/api/calls/note', auth, (req, res) => {
  const snap = registry.note(req.family, req.body);
  if (!snap) return res.status(404).json({ error: 'unknown call' });
  res.json({ ok: true });
});

app.post('/api/calls/end', auth, (req, res) => {
  const snap = registry.end(req.family, req.body);
  if (!snap) return res.status(404).json({ error: 'unknown call' });
  res.json({ ok: true, risk: snap.risk, level: snap.level });
});

app.post('/api/debug/log', auth, (req, res) => {
  const b = req.body || {};
  const entries = Array.isArray(b.entries) ? b.entries.slice(0, 500) : [{ t: b.t, msg: b.msg }];
  res.json({ stored: store.addDebug(req.family.familyId, entries) });
});

// ---------- Family dashboard ----------

app.get('/f/:familyId', (_req, res) => res.sendFile(path.join(PUBLIC_DIR, 'family.html')));

app.get('/api/f/:familyId', (req, res) => {
  const fam = store.byView(req.params.familyId, req.query.k);
  if (!fam) return res.status(404).json({ error: 'not found' });
  res.json({
    family: publicFamily(fam),
    appConnected: appConnected(fam.familyId),
    calls: registry.forFamily(fam.familyId).sort((a, b) => b.startedAt - a.startedAt),
    debug: store.getDebug(fam.familyId).slice(-300),
  });
});

// The child sends any WhatsApp message to the sandbox to (re)open the 24 h window.
app.post('/whatsapp/incoming', requireTwilio, (_req, res) => {
  res.type('text/xml').send(
    `<?xml version="1.0" encoding="UTF-8"?><Response><Message>🛡️ Kavach is active. Alerts will arrive here.</Message></Response>`,
  );
});

const server = http.createServer(app);
const wss = new WebSocketServer({ noServer: true, maxPayload: 256 * 1024 });

server.on('upgrade', (req, socket, head) => {
  const url = new URL(req.url, 'http://localhost');
  const { pathname } = url;
  if (pathname === '/app') {
    const fam = store.byToken(url.searchParams.get('token') || '');
    if (!fam) {
      socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n');
      socket.destroy();
      return;
    }
    wss.handleUpgrade(req, socket, head, (ws) => addAppSocket(fam.familyId, ws));
  } else if (pathname === '/media' || pathname === '/live') {
    wss.handleUpgrade(req, socket, head, (ws) => {
      if (pathname === '/media') handleTwilioStream(ws, registry, sttFactory ? { createStt: sttFactory } : {});
      else addDashboard(ws);
    });
  } else {
    socket.destroy();
  }
});

server.listen(config.port, () => {
  console.log(`Kavach listening on http://localhost:${server.address().port}`);
  console.log(`  speech-to-text: ${features.stt ? config.sttProvider : `OFF (set ${config.sttProvider === 'deepgram' ? 'DEEPGRAM_API_KEY' : 'SARVAM_API_KEY'})`}`);
  console.log(`  AI judge:       ${features.llm ? config.llmProvider : 'OFF (rules only; set VERTEX_API_KEY or service account)'}`);
  console.log(`  families:       ${store.families.length} registered (${store.file || 'memory'})`);
  if (!config.kavachLineNumber) console.log('  KAVACH_LINE_NUMBER is not set: the app cannot merge calls.');
  console.log(`  alerts:         ${features.alerts ? config.twilio.channel : 'dry-run (set Twilio keys)'}`);
  if (!config.adminKey) console.log('  ADMIN_KEY is not set: the main dashboard shows demo calls only.');
  if (!config.twilio.authToken) console.log('  TWILIO_AUTH_TOKEN is not set: calls to /voice are rejected.');
  if (config.publicUrl) console.log(`  Twilio voice webhook: ${config.publicUrl}/voice`);
});

export { app, server, config };
