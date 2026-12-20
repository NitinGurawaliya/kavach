import { test } from 'node:test';
import assert from 'node:assert/strict';
import { scoreSignals } from '../src/analyzer/signals.js';
import { autoCutDecision } from '../src/analyzer/autocut.js';
import { CallSession } from '../src/analyzer/session.js';
import { normalizePhone, samePhone } from '../src/phone.js';

test('phone numbers normalise to E.164 (India default)', () => {
  assert.equal(normalizePhone('98765 43210'), '+919876543210');
  assert.equal(normalizePhone('098765-43210'), '+919876543210');
  assert.equal(normalizePhone('+91 98765 43210'), '+919876543210');
  assert.equal(normalizePhone('919876543210'), '+919876543210');
  assert.equal(normalizePhone('whatsapp:+14155238886'), '+14155238886');
  assert.equal(normalizePhone('0044 20 7946 0958'), '+442079460958');
  assert.equal(normalizePhone('100'), '');
  assert.ok(samePhone('09876543210', '+919876543210'));
});

test('signal scoring follows the plan', () => {
  assert.deepEqual(scoreSignals({}).hits, []);
  assert.equal(scoreSignals({ remote_app_foreground: true }).floor, 80);
  assert.equal(scoreSignals({ banking_app_foreground: true }).add, 20);
  assert.equal(scoreSignals({ call_duration_min: 21 }).add, 15);
  assert.equal(scoreSignals({ call_duration_min: 46 }).add, 25);
  assert.equal(scoreSignals({ call_duration_min: 10 }).add, 0);
});

test('signals fold into session risk; risk still never drops', () => {
  const s = new CallSession({ useLlm: false });
  s.applySignals({ call_duration_min: 50 });
  assert.equal(s.risk, 25);
  s.applySignals({ banking_app_foreground: true });
  assert.equal(s.risk, 45);
  assert.equal(s.level, 'caution');
  s.applySignals({ banking_app_foreground: false });
  assert.equal(s.risk, 45);
  s.applySignals({ remote_app_foreground: true });
  assert.ok(s.risk >= 80);
  assert.equal(s.level, 'scam');
  assert.ok(s.snapshot().redFlags.some((f) => f.signal));
});

const snap = (o) => ({ level: 'scam', ruleHits: [], aiRisk: null, signals: {}, test: false, fromContact: false, cut: null, ...o });

test('auto-cut only when near-certain', () => {
  // caution never cuts, even with a critical hit
  assert.equal(autoCutDecision(snap({ level: 'caution', ruleHits: [{ critical: true, label: 'OTP', quote: 'otp' }] })).cut, false);
  // scam from non-critical rules only (arrest + police + money) -> warn, don't cut
  assert.equal(autoCutDecision(snap({ ruleHits: [{ critical: false, label: 'arrest' }], aiRisk: 80 })).cut, false);
  // critical rule hit
  assert.equal(autoCutDecision(snap({ ruleHits: [{ critical: true, label: 'Asked for an OTP', quote: 'OTP bataiye' }] })).cut, true);
  // AI >= 85
  assert.equal(autoCutDecision(snap({ aiRisk: 85 })).cut, true);
  assert.equal(autoCutDecision(snap({ aiRisk: 84 })).cut, false);
  // remote app in front
  assert.equal(autoCutDecision(snap({ signals: { remote_app_foreground: true } })).cut, true);
  // never test calls, contacts, or twice
  assert.equal(autoCutDecision(snap({ aiRisk: 99, test: true })).cut, false);
  assert.equal(autoCutDecision(snap({ aiRisk: 99, fromContact: true })).cut, false);
  assert.equal(autoCutDecision(snap({ aiRisk: 99, cut: { at: 1 } })).cut, false);
});

test('rules-only digital arrest (no OTP, no AI) warns but does not cut', () => {
  const s = new CallSession({ useLlm: false });
  s.addText('Main CBI se bol raha hoon, aap digital arrest mein hain, kisi ko mat bataiye, paise transfer kariye');
  const d = autoCutDecision(s.snapshot());
  assert.equal(s.level, 'scam');
  assert.equal(d.cut, false);
});
