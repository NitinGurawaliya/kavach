// Protected calls reported by the Kavach app, and pairing them with the Twilio leg.
//
// Flow: the app POSTs /api/calls/start when the parent answers an unknown caller. That
// creates the CallSession straight away (so device signals count even if the merge fails).
// When the merged Kavach line reaches Twilio, the stream is paired to a family:
//   0. if Kavach called the parent's phone (join), the call it was made for,
//   1. by From == a family's parent phone (normalised),
//   2. else with a /api/calls/start within PAIR_WINDOW_MS that has no Twilio leg yet, but only
//      if a single family has one: guessing could show a call to the wrong family,
//   3. else it is an "Unpaired call", still analysed and shown on the main dashboard.
import { CallSession } from './analyzer/session.js';
import { guard } from './guardian.js';
import { familyContext } from './alerts.js';
import { normalizePhone } from './phone.js';
import { config } from './config.js';
import { sendToApp } from './devices.js';

export class CallRegistry {
  /** @param {import('./store.js').FamilyStore} store */
  constructor(store, opts = {}) {
    this.store = store;
    this.calls = new Map(); // callId -> {session, family, startedAt, twilio: bool, appEnded: bool}
    this.sendAlerts = opts.sendAlerts ?? true;
    this.useLlm = opts.useLlm;
    this.judge = opts.judge;
  }

  _newSession(family, extra) {
    const session = new CallSession({ familyId: family?.familyId, useLlm: this.useLlm, judge: this.judge, ...extra });
    guard(session, { sendAlerts: this.sendAlerts, ctx: family ? familyContext(family) : undefined });
    return session;
  }

  /** App: parent answered an unknown caller (or the setup screen's test call). */
  start(family, body = {}) {
    const test = Boolean(body.test);
    const other = normalizePhone(body.otherNumber) || String(body.otherNumber || '').slice(0, 30);
    const label = test ? `Test call from ${family.parentName}` : `${family.parentName} ↔ ${other || 'unknown number'}`;
    const session = this._newSession(family, { source: 'call', label, test, otherNumber: other, mode: 'signals-only' });
    session.logEvent('app', test ? 'Test call started from the setup screen' : `Protected call started (${other || 'unknown'})`);
    const rec = { session, family, startedAt: Date.now(), twilio: false, appEnded: false };
    this.calls.set(session.id, rec);
    session.emit('update', session.snapshot());
    this._trim();
    return { callId: session.id };
  }

  _own(family, callId) {
    const rec = this.calls.get(String(callId || ''));
    return rec && rec.family?.familyId === family.familyId ? rec : null;
  }

  /** App: latest on-device signals. Unknown callId -> the family's newest live call. */
  signal(family, body = {}) {
    const rec = this._own(family, body.callId) || this._latestLive(family.familyId);
    if (!rec) return null;
    const signals = body.signals && typeof body.signals === 'object' ? body.signals : {};
    const clean = {};
    for (const [k, v] of Object.entries(signals)) {
      if (typeof v === 'boolean' || typeof v === 'number') clean[k] = v;
      else if (typeof v === 'string') clean[k] = v.slice(0, 80);
    }
    rec.session.applySignals(clean);
    return rec.session.snapshot();
  }

  /** App: merge result etc. ({event:'merge_failed'|'merged', detail}) */
  note(family, body = {}) {
    const rec = this._own(family, body.callId);
    if (!rec) return null;
    rec.session.logEvent('app', String(body.event || 'note') + (body.detail ? `: ${String(body.detail).slice(0, 200)}` : ''));
    if (body.event === 'merge_failed') rec.session.mode = 'signals-only';
    rec.session.emit('update', rec.session.snapshot());
    return rec.session.snapshot();
  }

  end(family, body = {}) {
    const rec = this._own(family, body.callId);
    if (!rec) return null;
    rec.appEnded = true;
    rec.session.logEvent('app', 'Call ended on the phone');
    if (!rec.twilio && !rec.session.endedAt) rec.session.end();
    return rec.session.snapshot();
  }

  /** The family's call, if it is still going on. */
  live(family, callId) {
    const rec = this._own(family, callId);
    return rec && !rec.appEnded && !rec.session.endedAt ? rec : null;
  }

  isLive(callId) {
    const rec = this.calls.get(String(callId || ''));
    return Boolean(rec && !rec.appEnded && !rec.session.endedAt);
  }

  _latestLive(familyId) {
    let best = null;
    for (const rec of this.calls.values()) {
      if (rec.family?.familyId === familyId && !rec.session.endedAt && (!best || rec.startedAt > best.startedAt)) best = rec;
    }
    return best;
  }

  /** Newest start waiting for its Twilio leg; null if several families have one. */
  _recentUnpaired({ familyId } = {}) {
    const now = Date.now();
    let best = null;
    for (const rec of this.calls.values()) {
      if (rec.twilio || rec.twilioDone || rec.session.endedAt || !rec.family) continue;
      if (familyId && rec.family.familyId !== familyId) continue;
      if (now - rec.startedAt > config.pairWindowMs) continue;
      if (best && best.family.familyId !== rec.family.familyId) return null;
      if (!best || rec.startedAt > best.startedAt) best = rec;
    }
    return best;
  }

  /**
   * Twilio stream started. Returns the session to feed transcripts into.
   * @param {{from?:string, callId?:string}} p callId: set when Kavach made this call itself
   * @returns {{session: CallSession, pairedBy: 'join'|'from'|'recent'|'none', rec: object|null}}
   */
  pairTwilio({ from = '', callId = '' } = {}) {
    if (this.isLive(callId)) return this._attach(this.calls.get(callId), 'join');
    // Sign-up does not prove who owns a number, so a later sign-up with the same number must not
    // take over its calls: the oldest one wins, unless only a newer one (the phone was set up
    // again) has just reported a call.
    const sameNumber = this.store.allByParentPhone(from);
    const byFrom = sameNumber[0];
    if (byFrom) {
      for (const f of sameNumber) {
        const rec = this._recentUnpaired({ familyId: f.familyId });
        if (rec) return this._attach(rec, 'from');
      }
      // The parent's phone dialled Kavach with no protected call reported: a manual merge
      // or an old app. Analyse it for that family.
      const session = this._newSession(byFrom, { source: 'call', label: `${byFrom.parentName}: call via Kavach line` });
      session.logEvent('twilio', `Kavach line joined from ${normalizePhone(from) || from} (no app call to pair with)`);
      const r = { session, family: byFrom, startedAt: Date.now(), twilio: true, appEnded: true };
      this.calls.set(session.id, r);
      return { session, pairedBy: 'from', rec: r };
    }
    const rec = this._recentUnpaired();
    if (rec) return this._attach(rec, 'recent');
    const session = this._newSession(null, { source: 'call', label: `Unpaired call${from ? ` from ${from}` : ''}` });
    session.logEvent('twilio', 'No family matched this call');
    return { session, pairedBy: 'none', rec: null };
  }

  _attach(rec, how) {
    rec.twilio = true;
    rec.session.mode = 'audio';
    rec.session.logEvent('twilio', `Kavach line merged (paired by ${{ join: 'Kavach calling the phone', from: 'parent phone', recent: 'recent call start' }[how]})`);
    rec.session.emit('update', rec.session.snapshot());
    // The phone shows "listening" only once the server really gets the audio.
    sendToApp(rec.family.familyId, { type: 'joined', callId: rec.session.id });
    return { session: rec.session, pairedBy: how, rec };
  }

  /** Twilio stream stopped. End the session unless the app still reports the call live. */
  twilioStopped(rec, session) {
    if (rec) {
      rec.twilio = false;
      rec.twilioDone = true;
      session.logEvent('twilio', 'Kavach line left the call');
      if (rec.appEnded && !session.endedAt) session.end();
      else session.emit('update', session.snapshot());
    } else if (!session.endedAt) {
      session.end();
    }
  }

  forFamily(familyId) {
    return [...this.calls.values()].filter((r) => r.family?.familyId === familyId).map((r) => r.session.snapshot());
  }

  _trim() {
    while (this.calls.size > 300) this.calls.delete(this.calls.keys().next().value);
  }
}
