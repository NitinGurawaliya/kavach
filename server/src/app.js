// The Kavach web app: HTTP routes and WebSocket endpoints, without anything tied to where it
// runs. src/server.js runs it on Node; src/cloudflare/worker.js runs it in a Durable Object.
import express from 'express';
import { config, features } from './config.js';
import { addDashboard } from './hub.js';
import { handleTwilioStream } from './twilio-media.js';
import { listSamples, runDemo } from './demo.js';
import { publicFamily } from './store.js';
import { CallRegistry } from './calls.js';
import { addAppSocket, appConnected } from './devices.js';
import { familyContext, sendToFamily, welcomeMessage } from './alerts.js';
import { callParent, hangUp, joinAllowedTo, joinConfigured } from './join.js';
import { normalizePhone } from './phone.js';
import { RateLimiter, isAdminRequest, issueStreamToken, requireTwilio } from './security.js';

const HOUR = 3_600_000;

/**
 * Sign-up and call limits. The IP can be spoofed behind some proxies; the other two do not depend on it.
 * @param {(name:string, max:number, windowMs:number) => {allowed(key:string):boolean, add(key:string):void}} [make]
 */
export function signupLimits(make = (_name, max, windowMs) => new RateLimiter(max, windowMs)) {
  return {
    ip: make('ip', config.signup.perIpHour, HOUR),
    number: make('number', config.signup.perNumberDay, 24 * HOUR),
    total: make('total', config.signup.totalPerHour, HOUR),
    joinNumber: make('joinNumber', config.join.perNumberDay, 24 * HOUR),
    joinTotal: make('joinTotal', config.join.totalPerDay, 24 * HOUR),
  };
}

function escapeXml(s) {
  return String(s).replace(/[<>&'"]/g, (c) => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;', "'": '&apos;', '"': '&quot;' })[c]);
}

/**
 * @param {object} o
 * @param {import('./store.js').FamilyStore} o.store
 * @param {ReturnType<typeof signupLimits>} [o.limits]
 * @param {(req: import('express').Request) => string} [o.clientIp]
 */
export function createKavach({ store, limits = signupLimits(), clientIp = (req) => req.ip }) {
  const registry = new CallRegistry(store);
  // sttFactory: tests replace speech-to-text for Twilio streams with a fake.
  const state = { sttFactory: null, lastActivity: 0 };

  const app = express();
  app.set('trust proxy', true); // correct https links behind a proxy
  app.use(express.urlencoded({ extended: false }));
  app.use(express.json({ limit: '200kb' }));

  // Kavach stays silent on the call and opens a live audio stream to /media.
  function streamAudio(req, res, { from, callId }) {
    const host = config.publicUrl ? new URL(config.publicUrl).host : req.headers.host;
    const token = issueStreamToken({ from, callSid: req.body?.CallSid, callId });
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
  }

  // Twilio calls this when someone dials (or merges a call into) the Kavach number.
  app.post('/voice', requireTwilio, (req, res) => streamAudio(req, res, { from: req.body?.From || '' }));

  // ... and this when the parent's phone answers a call that Kavach made (/api/calls/join).
  app.post('/voice/join', requireTwilio, (req, res) => {
    const callId = String(req.query.call || '');
    if (!registry.isLive(callId)) return res.type('text/xml').send('<?xml version="1.0" encoding="UTF-8"?><Response><Hangup/></Response>');
    streamAudio(req, res, { from: req.body?.To || '', callId });
  });

  // Twilio reports each step of that call: did the phone ring, was it busy, did the carrier refuse it.
  app.post('/voice/status', requireTwilio, (req, res) => {
    const b = req.body || {};
    const text = [`Kavach's call to the phone: ${b.CallStatus}`, b.SipResponseCode && `SIP ${b.SipResponseCode}`, b.ErrorCode && `error ${b.ErrorCode}`]
      .filter(Boolean).join(', ');
    console.log(`[call ${req.query.call}] ${text}`);
    const session = registry.calls.get(String(req.query.call || ''))?.session;
    if (session) {
      session.logEvent('twilio', text);
      session.emit('update', session.snapshot());
    }
    res.status(204).end();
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

  // The phones' own logs, for the owner to find out why a call was not joined.
  app.get('/api/admin/logs', (req, res) => {
    if (!isAdminRequest(req)) return res.status(403).json({ error: 'needs the admin key' });
    res.json(Object.fromEntries(store.debug));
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

  // Setup screen on the parent's phone registers the family.
  app.post('/api/families', async (req, res) => {
    const b = req.body || {};
    if (!b.parentPhone || !b.childWhatsapp) return res.status(400).json({ error: 'parentPhone and childWhatsapp are required' });
    if (!b.consentAt) return res.status(400).json({ error: 'parent consent is required' });
    const checks = [
      [limits.ip, clientIp(req)],
      [limits.number, normalizePhone(b.childWhatsapp) || String(b.childWhatsapp)],
      [limits.total, 'all'],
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
    state.lastActivity = Date.now();
    next();
  }

  app.post('/api/calls/start', auth, (req, res) => res.json(registry.start(req.family, req.body)));

  // The app asks Kavach to call this phone, then answers and merges that call. Only the family's own
  // number is ever called, only during a protected call. The app may ask again if the call did not arrive.
  app.post('/api/calls/join', auth, async (req, res) => {
    const rec = registry.live(req.family, req.body?.callId);
    if (!rec) return res.status(404).json({ error: 'no live call' });
    if (rec.twilio || rec.twilioDone || rec.join?.busy) return res.status(409).json({ error: 'already on this call' });
    if (rec.join?.count >= 3) return res.status(429).json({ error: 'tried 3 times already' });
    const to = req.family.parentPhone;
    if (!joinConfigured()) return res.status(503).json({ error: 'Twilio or KAVACH_LINE_NUMBER is not set' });
    if (!joinAllowedTo(to)) return res.status(403).json({ error: 'Kavach does not call numbers in this country' });
    if (!rec.join) { // tries that never connect cost nothing, so they count once
      if (!limits.joinNumber.allowed(to) || !limits.joinTotal.allowed('all')) return res.status(429).json({ error: 'daily call limit reached' });
      limits.joinNumber.add(to);
      limits.joinTotal.add('all');
      rec.join = { sid: '', count: 0 };
    }
    rec.join.count++;
    rec.join.busy = true;
    try {
      if (rec.join.sid) await hangUp(rec.join.sid); // never two at once
      rec.join.sid = '';
      const query = `?call=${encodeURIComponent(rec.session.id)}`;
      rec.join.sid = await callParent(to, `${baseUrl(req)}/voice/join${query}`, `${baseUrl(req)}/voice/status${query}`);
      rec.session.logEvent('twilio', 'Kavach is calling the phone to join');
      if (!registry.live(req.family, rec.session.id)) await hangUp(rec.join.sid); // ended meanwhile
      res.json({ calling: true, maxSeconds: config.join.maxSeconds });
    } catch (err) {
      console.error('join failed:', err.message);
      rec.session.logEvent('twilio', `Kavach could not call the phone: ${err.message}`);
      res.status(502).json({ error: err.message });
    } finally {
      rec.join.busy = false;
    }
  });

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
    const sid = registry.calls.get(req.body.callId)?.join?.sid;
    if (sid) hangUp(sid); // stop paying at once
    res.json({ ok: true, risk: snap.risk, level: snap.level });
  });

  app.post('/api/debug/log', auth, (req, res) => {
    const b = req.body || {};
    const entries = Array.isArray(b.entries) ? b.entries.slice(0, 500) : [{ t: b.t, msg: b.msg }];
    res.json({ stored: store.addDebug(req.family.familyId, entries) });
  });

  // ---------- Family dashboard ----------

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

  /**
   * Decide about a WebSocket before accepting it.
   * @param {URL} url
   * @returns {{status:number}|{accept:(ws:object)=>void}}
   */
  function openSocket(url) {
    switch (url.pathname) {
      case '/app': {
        const fam = store.byToken(url.searchParams.get('token') || '');
        return fam ? { accept: (ws) => addAppSocket(fam.familyId, ws) } : { status: 401 };
      }
      case '/media':
        return { accept: (ws) => handleTwilioStream(ws, registry, state.sttFactory ? { createStt: state.sttFactory } : {}) };
      case '/live':
        return { accept: addDashboard };
      default:
        return { status: 404 };
    }
  }

  return { app, registry, state, openSocket };
}
