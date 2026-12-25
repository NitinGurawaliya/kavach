import { test } from 'node:test';
import assert from 'node:assert/strict';
import { scoreSignals } from '../src/analyzer/signals.js';
import { autoCutDecision } from '../src/analyzer/autocut.js';
import { quoteIsReal } from '../src/analyzer/llm.js';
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
  // an OTP on its own could be a delivery: never enough, with or without AI
  const otp = { id: 'otp_request', critical: true, label: 'Asked for an OTP', quote: 'OTP bataiye' };
  const bank = { id: 'kyc_account', critical: false, label: 'KYC', quote: 'KYC band' };
  assert.equal(autoCutDecision(snap({ ruleHits: [otp] })).cut, false);
  // AI unavailable: OTP plus a scam story
  assert.equal(autoCutDecision(snap({ ruleHits: [otp, bank] })).cut, true);
  // AI working but not convinced: the rules alone may not cut
  assert.equal(autoCutDecision(snap({ aiDecides: true, aiRisk: 20, aiVerdict: 'safe', ruleHits: [otp, bank] })).cut, false);
  // AI convinced, with a real quote, and the rules saw something
  const ai = { aiDecides: true, aiRisk: 90, aiVerdict: 'scam', aiVerified: true, aiScamChecks: 1, redFlags: [{ quote: 'OTP bataiye', why: 'Bank never asks' }] };
  assert.equal(autoCutDecision(snap({ ...ai, ruleHits: [otp] })).cut, true);
  assert.equal(autoCutDecision(snap({ ...ai, aiRisk: 84, ruleHits: [otp] })).cut, false);
  // AI convinced but alone: needs a second check, and never on invented quotes
  assert.equal(autoCutDecision(snap(ai)).cut, false);
  assert.equal(autoCutDecision(snap({ ...ai, aiScamChecks: 2 })).cut, true);
  assert.equal(autoCutDecision(snap({ ...ai, aiVerified: false, ruleHits: [otp] })).cut, false);
  // remote app in front
  assert.equal(autoCutDecision(snap({ signals: { remote_app_foreground: true } })).cut, true);
  // never test calls, contacts, or twice
  assert.equal(autoCutDecision(snap({ ...ai, ruleHits: [otp], test: true })).cut, false);
  assert.equal(autoCutDecision(snap({ ...ai, ruleHits: [otp], fromContact: true })).cut, false);
  assert.equal(autoCutDecision(snap({ ...ai, ruleHits: [otp], cut: { at: 1 } })).cut, false);
});

test('rules-only digital arrest (no OTP, no AI) warns but does not cut', () => {
  const s = new CallSession({ useLlm: false });
  s.addText('Main CBI se bol raha hoon, aap digital arrest mein hain, kisi ko mat bataiye, paise transfer kariye');
  const d = autoCutDecision(s.snapshot());
  assert.equal(s.level, 'scam');
  assert.equal(d.cut, false);
});

const verdict = (o) => ({ risk: 5, verdict: 'safe', redFlags: [], scamType: null, parentMessageHi: '', parentMessageEn: '', familySummary: '', ...o });
const talk = async (judge, ...lines) => {
  const s = new CallSession({ useLlm: true, judge });
  for (const l of lines) { s.addText(l); await s.settle(); }
  return s.snapshot();
};

test('a delivery OTP the AI finds genuine gives no warning and no cut', async () => {
  const s = await talk(async () => verdict(), 'Parcel aaya hai, OTP bata dijiye');
  assert.equal(s.level, 'safe');
  assert.equal(autoCutDecision(s).cut, false);
});

test('invented AI quotes are dropped and cannot raise a scam or cut', async () => {
  const s = await talk(async () => verdict({ risk: 99, verdict: 'scam', redFlags: [{ quote: 'transfer all your money to me now', why: 'x' }] }), 'Parcel aaya hai, OTP bata dijiye', 'Main gate par khada hoon, jaldi aa jaiye please');
  assert.equal(s.redFlags.some((f) => /transfer all/.test(f.quote)), false);
  assert.equal(s.level, 'caution');
  assert.equal(autoCutDecision(s).cut, false);
  assert.ok(s.events.some((e) => /nobody said/.test(e.text)));
});

test('an AI that wrongly says safe cannot hide strong warning signs', async () => {
  const s = await talk(async () => verdict(), 'Main SBI se bol raha hoon, aapka KYC band hai, OTP bataiye');
  assert.equal(s.level, 'caution');
});

test('one failed AI check does not undo its earlier verdict', async () => {
  let n = 0;
  const s = await talk(async () => { if (n++) throw new Error('timeout'); return verdict(); }, 'Parcel aaya hai, OTP bata dijiye', 'Main neeche gate par khada hoon aunty');
  assert.equal(s.level, 'safe');
  assert.equal(s.aiError, 'timeout');
});

test('quotes are matched loosely but never invented', () => {
  const t = 'Namaste, aapke phone par jo OTP aaya hai, woh bata dijiye. आपका खाता बंद हो जाएगा।';
  assert.ok(quoteIsReal('jo OTP aaya hai woh bata dijiye', t));
  assert.ok(quoteIsReal('aapke phone par jo otp aya hai', t));
  assert.ok(quoteIsReal('खाता बंद हो जाएगा', t));
  assert.equal(quoteIsReal('aap ka card number bataiye', t), false);
  assert.equal(quoteIsReal('CVV', t), false);
  assert.equal(quoteIsReal('', t), false);
});

test('AI and certain rules agree: cut even if the AI misquoted the caller', async () => {
  const s = await talk(async () => verdict({ risk: 92, verdict: 'scam', redFlags: [{ quote: 'something nobody ever said here', why: 'x' }] }), 'Main SBI se bol raha hoon, aapka KYC band hai, OTP bataiye');
  assert.equal(s.level, 'scam');
  const d = autoCutDecision(s);
  assert.equal(d.cut, true);
  assert.match(d.reason, /OTP/);
});
