// Connects a call session to the outside world: dashboard updates,
// the warning beep inside the call, and WhatsApp/SMS alerts to the family.
import { publish, forget } from './hub.js';
import { sendScamAlerts } from './alerts.js';
import { beepPattern } from './audio/mulaw.js';

/**
 * @param {import('./analyzer/session.js').CallSession} session
 * @param {object} [opts]
 * @param {(mulaw: Buffer) => void} [opts.playIntoCall] plays audio to everyone on the call
 * @param {boolean} [opts.sendAlerts] false in demo mode unless asked
 */
export function guard(session, opts = {}) {
  const { playIntoCall, sendAlerts = true } = opts;

  session.on('update', (snap) => publish({ type: 'update', session: snap }));

  session.on('level', async (level, snap) => {
    publish({ type: 'level', level, session: snap });

    if (level === 'caution' && playIntoCall) {
      playIntoCall(beepPattern({ count: 1, toneMs: 180, freq: 880, volume: 0.3 }));
    }

    if (level === 'scam') {
      if (playIntoCall) playIntoCall(beepPattern({ count: 3 }));
      const results = await sendScamAlerts(snap, { dryRun: !sendAlerts });
      for (const r of results) {
        session.recordAlert({ to: r.who, phone: r.to, ok: r.ok, dryRun: Boolean(r.dryRun), error: r.error, body: r.body });
      }
    }
  });

  session.on('end', (snap) => {
    publish({ type: 'end', session: snap });
    forget(snap.id);
  });

  return session;
}
