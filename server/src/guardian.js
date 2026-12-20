// Connects a call session to the outside world: dashboard updates, the warning beep
// inside the call, the Kavach app on the parent's phone (banner / auto-cut), and
// WhatsApp/SMS alerts to the family.
import { publish, forget } from './hub.js';
import { sendScamAlerts, sendToFamily, cautionMessage, cutMessage, envContext } from './alerts.js';
import { beepPattern } from './audio/mulaw.js';
import { sendToApp } from './devices.js';
import { autoCutDecision } from './analyzer/autocut.js';

const DEFAULT_HI = {
  caution: 'सावधान रहिए: इस कॉल में कुछ खतरे के संकेत हैं। किसी को OTP, PIN या पैसे मत दीजिए।',
  scam: 'यह कॉल धोखा लग रहा है। OTP, PIN या पैसे किसी को मत दीजिए। फ़ोन काट दीजिए।',
};

export function appReasons(snap) {
  const top = snap.redFlags[0];
  return {
    reasonHi: snap.parentMessageHi || DEFAULT_HI[snap.level] || DEFAULT_HI.caution,
    reasonEn: snap.parentMessageEn || (top ? `${top.why}: "${top.quote}"` : 'Warning signs on this call.'),
  };
}

export function cutReasonsHi(snap, childName) {
  return `यह कॉल धोखा थी, इसलिए काट दी गई। किसी को OTP या पैसे मत दीजिए। ${childName} को आपके बारे में बता दिया गया है।`;
}

/**
 * @param {import('./analyzer/session.js').CallSession} session
 * @param {object} [opts]
 * @param {(mulaw: Buffer) => void} [opts.playIntoCall] plays audio to everyone on the call
 *   (can also be set later as session.playIntoCall, when the Twilio leg arrives)
 * @param {boolean} [opts.sendAlerts] false in demo mode unless asked
 * @param {import('./alerts.js').AlertContext} [opts.ctx] who to alert (defaults to .env family)
 */
export function guard(session, opts = {}) {
  if (session._guarded) return session;
  session._guarded = true;
  const { sendAlerts = true } = opts;
  if (opts.playIntoCall) session.playIntoCall = opts.playIntoCall;
  const ctx = opts.ctx || envContext();
  const play = (buf) => session.playIntoCall?.(buf);
  const dryRun = !sendAlerts || session.test;

  const record = (results) => {
    for (const r of results) {
      session.recordAlert({ to: r.who, phone: r.to, ok: r.ok, dryRun: Boolean(r.dryRun), error: r.error, body: r.body, kind: r.kind });
    }
  };

  const checkCut = (snap) => {
    if (session.cut || session._cutting) return;
    const d = autoCutDecision(snap);
    if (!d.cut) return;
    session._cutting = true;
    session.markCut(d);
    const after = session.snapshot();
    console.log(`[cut] call ${session.id} family ${session.familyId || '-'}: ${d.evidence.join(' | ')}`);
    if (session.familyId) {
      sendToApp(session.familyId, {
        type: 'cut',
        callId: session.id,
        reasonHi: cutReasonsHi(after, ctx.childName),
        reasonEn: `This call was a scam, so Kavach cut it (${d.reason}). Never share an OTP or money. ${ctx.childName} has been told.`,
      });
    }
    sendToFamily(ctx, cutMessage(after, ctx, d.reason), 'cut', { dryRun }).then(record);
  };

  session.on('update', (snap) => {
    publish({ type: 'update', session: snap });
    checkCut(snap);
  });

  session.on('level', async (level, snap) => {
    publish({ type: 'level', level, session: snap });
    if (session.familyId) sendToApp(session.familyId, { type: 'risk', callId: session.id, level, risk: snap.risk, ...appReasons(snap) });

    if (level === 'caution') {
      play(beepPattern({ count: 1, toneMs: 180, freq: 880, volume: 0.3 }));
      if (!session.test) record(await sendToFamily(ctx, cautionMessage(snap, ctx), 'caution', { dryRun }));
    }

    if (level === 'scam') {
      play(beepPattern({ count: 3 }));
      if (!session.test) record(await sendScamAlerts(snap, { dryRun, ctx }));
    }
  });

  session.on('end', (snap) => {
    publish({ type: 'end', session: snap });
    forget(snap.id);
  });

  return session;
}
