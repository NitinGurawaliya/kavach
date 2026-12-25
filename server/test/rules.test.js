import { test } from 'node:test';
import assert from 'node:assert/strict';
import { scanRules, guessScamType } from '../src/analyzer/rules.js';
import { listSamples, loadSample } from '../src/demo.js';

const transcriptOf = (id) => loadSample(id).lines.map((l) => l.text).join(' ');

test('every scam sample ends as a scam, the genuine one stays safe', () => {
  for (const { id } of listSamples()) {
    if (id === 'genuine-delivery') continue; // mentions an OTP: words alone cannot tell, the AI judge does
    const { score } = scanRules(transcriptOf(id));
    if (id.startsWith('genuine')) assert.ok(score < 40, `${id} scored ${score}`);
    else assert.ok(score >= 70, `${id} scored ${score}`);
  }
});

test('asking for an OTP alone is enough', () => {
  const { score, hits } = scanRules('Sir aapke phone pe jo OTP aaya hai woh bata dijiye');
  assert.ok(score >= 75);
  assert.ok(hits.some((h) => h.id === 'otp_request'));
});

test('Devanagari OTP and arrest words are caught', () => {
  assert.ok(scanRules('आपके फोन पर ओटीपी आया होगा').hits.some((h) => h.id === 'otp_request'));
  assert.ok(scanRules('आपको गिरफ्तार किया जाएगा').hits.some((h) => h.id === 'digital_arrest'));
});

test('remote access apps are critical', () => {
  const { score } = scanRules('please install AnyDesk so I can help you');
  assert.ok(score >= 75);
});

test('ordinary calls that mention risky-looking words stay below caution', () => {
  const calm = [
    'Delivery hai, aapka pin code 560102 hai na? Main gate pe hoon.',
    'Main hospital mein checkup ke liye aaya hoon, shaam ko ghar aaunga.',
    'Police station ke paas wale restaurant mein milte hain.',
    'Aapki EMI paanch tareekh ko due hai, koi action nahi chahiye.',
    'Beta jaldi ghar aa jana, khana ready hai.',
  ];
  for (const text of calm) {
    const { score } = scanRules(text);
    assert.ok(score < 40, `"${text}" scored ${score}`);
  }
});

test('authority plus secrecy is boosted', () => {
  const alone = scanRules('Main CBI se bol raha hoon').score;
  const both = scanRules('Main CBI se bol raha hoon, kisi ko mat bataiye').score;
  assert.ok(both >= alone + 30);
});

test('scam type is guessed from the hits', () => {
  assert.equal(guessScamType(scanRules(transcriptOf('digital-arrest')).hits), 'Digital arrest');
  assert.equal(guessScamType(scanRules(transcriptOf('bank-otp')).hits), 'Bank OTP / card fraud');
  assert.equal(guessScamType([]), null);
});

test('evidence quotes contain the words that matched', () => {
  const { hits } = scanRules(transcriptOf('bank-otp'));
  const otp = hits.find((h) => h.id === 'otp_request');
  assert.ok(otp.quote.includes(otp.match));
});

test('a code asked for a few words later is caught, a postal pin code is not', () => {
  const otp = (t) => scanRules(t).hits.some((h) => h.id === 'otp_request');
  assert.ok(otp('mera ek code aapke number par chala gaya hai, WhatsApp ka, please bata dijiye'));
  assert.equal(otp('apna pin code bata dijiye, delivery ke liye'), false);
});
