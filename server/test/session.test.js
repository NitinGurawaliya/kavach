import { test } from 'node:test';
import assert from 'node:assert/strict';
import { CallSession } from '../src/analyzer/session.js';
import { _internal } from '../src/analyzer/llm.js';
import { linearToMulaw, mulawToLinear, beepPattern } from '../src/audio/mulaw.js';
import { sendScamAlerts, parentMessage, familyMessage } from '../src/alerts.js';
import { runDemo } from '../src/demo.js';

test('AI judge can raise the risk above the rules', async () => {
  const judge = async () => ({
    risk: 82, verdict: 'scam', scamType: 'Investment / job', redFlags: [{ quote: 'double your money', why: 'guaranteed returns' }],
    parentMessageHi: 'फ़ोन काट दीजिए', parentMessageEn: 'Hang up', familySummary: 'Fake investment pitch',
  });
  const s = new CallSession({ useLlm: true, judge });
  const levels = [];
  s.on('level', (l) => levels.push(l));
  s.addText('Invest one lakh today and we will double your money in a week, guaranteed.');
  await s.settle();
  const snap = s.snapshot();
  assert.equal(snap.level, 'scam');
  assert.equal(snap.risk, 82);
  assert.equal(snap.scamType, 'Investment / job');
  assert.deepEqual(levels, ['scam']);
});

test('risk never goes down during a call', async () => {
  let calls = 0;
  const judge = async () => (calls++ === 0 ? { risk: 75, verdict: 'scam', redFlags: [{ quote: 'sending money urgently', why: 'pressure' }], scamType: 'Other', parentMessageHi: '', parentMessageEn: '', familySummary: '' }
    : { risk: 5, verdict: 'safe', redFlags: [], scamType: null, parentMessageHi: '', parentMessageEn: '', familySummary: '' });
  const s = new CallSession({ useLlm: true, judge });
  s.addText('Some suspicious sentence about sending money urgently to a new account number');
  await s.settle();
  s.addText('Okay never mind, have a nice day, take care, goodbye, see you soon, bye bye for now');
  await s.settle();
  assert.equal(s.snapshot().level, 'scam');
  assert.equal(s.snapshot().risk, 75);
});

test('a failing AI judge falls back to the rules', async () => {
  const s = new CallSession({ useLlm: true, judge: async () => { throw new Error('timeout'); } });
  s.addText('Aapka OTP bataiye jaldi');
  await s.settle();
  const snap = s.snapshot();
  assert.equal(snap.level, 'scam');
  assert.equal(snap.aiError, 'timeout');
  assert.ok(snap.redFlags.length > 0);
});

test('AI reply JSON is parsed even with text around it, and clamped', () => {
  const parsed = _internal.clampResult(_internal.extractJson('Sure:\n{"risk": 140, "verdict": "weird", "red_flags": []}\n'));
  assert.equal(parsed.risk, 100);
  assert.equal(parsed.verdict, 'scam');
});

test('µ-law encode/decode round trip stays close', () => {
  for (const v of [0, 1000, -1000, 12000, -30000]) {
    const back = mulawToLinear(linearToMulaw(v));
    assert.ok(Math.abs(back - v) <= Math.max(16, Math.abs(v) * 0.07), `${v} -> ${back}`);
  }
  const beep = beepPattern({ count: 3, toneMs: 200, gapMs: 100 });
  assert.equal(beep.length, 3 * (1600 + 800));
});

test('without Twilio keys, alerts are a dry run that shows the messages', async () => {
  const s = new CallSession({ useLlm: false });
  s.addText('Main CBI se bol raha hoon, aap digital arrest mein hain, kisi ko mat bataiye, paise transfer kariye');
  const results = await sendScamAlerts(s.snapshot());
  for (const r of results) assert.equal(r.dryRun, true);
  assert.match(parentMessage(s.snapshot()), /OTP|Hang up|फ़ोन/);
  assert.match(familyMessage(s.snapshot()), /Red flags/);
});

test('demo mode replays a sample end to end', async () => {
  const snap = await runDemo('digital-arrest', { speed: 0, useLlm: false });
  assert.equal(snap.level, 'scam');
  assert.ok(snap.endedAt);
  assert.ok(snap.alerts.length >= 1);
  const safe = await runDemo('genuine-clinic', { speed: 0, useLlm: false });
  assert.equal(safe.level, 'safe');
});
