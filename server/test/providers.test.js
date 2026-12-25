import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { EventEmitter } from 'node:events';
import { mulawToPcm16, parseSarvamMessage, sarvamUrl, SarvamStream } from '../src/stt/sarvam.js';
import { linearToMulaw, mulawToLinear } from '../src/audio/mulaw.js';
import { vertexBody, vertexEndpoint, vertexText, judgeWithVertex } from '../src/analyzer/vertex.js';
import { _internal } from '../src/analyzer/llm.js';

const fixture = (f) => JSON.parse(readFileSync(new URL(`./fixtures/${f}`, import.meta.url), 'utf8'));

test('Sarvam: µ-law converts to 16-bit little-endian PCM, 2 bytes per sample', () => {
  const samples = [0, 1000, -1000, 12000, -30000];
  const mulaw = Buffer.from(samples.map(linearToMulaw));
  const pcm = mulawToPcm16(mulaw);
  assert.equal(pcm.length, mulaw.length * 2);
  for (let i = 0; i < samples.length; i++) assert.equal(pcm.readInt16LE(i * 2), mulawToLinear(mulaw[i]));
  // µ-law silence (0xff) is PCM zero.
  assert.equal(mulawToPcm16(Buffer.from([0xff])).readInt16LE(0), 0);
});

test('Sarvam: 8 kHz is set on the connection with codemix and saaras:v4', () => {
  const url = new URL(sarvamUrl({ url: 'wss://api.sarvam.ai/speech-to-text-realtime/ws', language: 'hi-IN', model: 'saaras:v4', mode: 'codemix', encoding: 'linear16', streamType: 'balanced' }));
  assert.equal(url.pathname, '/speech-to-text-realtime/ws');
  assert.equal(url.searchParams.get('sample_rate'), '8000');
  assert.equal(url.searchParams.get('mode'), 'codemix');
  assert.equal(url.searchParams.get('model'), 'saaras:v4');
  assert.equal(url.searchParams.get('language_code'), 'hi-IN');
  assert.equal(url.searchParams.get('encoding'), 'linear16');
});

test('Sarvam: server messages parse into final / interim / error / ignore', () => {
  const kinds = fixture('sarvam-messages.json').map((m) => parseSarvamMessage(JSON.stringify(m)));
  assert.deepEqual(kinds.map((k) => k.kind), ['ignore', 'ignore', 'interim', 'ignore', 'ignore', 'final', 'error', 'ignore', 'ignore']);
  assert.equal(kinds[5].text, 'आपके phone पर जो OTP आया है वो बताइए');
  assert.equal(kinds[6].fatal, false);
  assert.equal(parseSarvamMessage('not json').kind, 'ignore');
});

class FakeWs extends EventEmitter {
  static OPEN = 1;
  constructor(url, opts) {
    super();
    this.url = url;
    this.opts = opts;
    this.sent = [];
    this.readyState = 0;
    FakeWs.last = this;
  }
  send(m) { this.sent.push(JSON.parse(m)); }
  close() { this.readyState = 3; this.emit('close', 1000, ''); }
  doOpen() { this.readyState = 1; this.emit('open'); }
}

test('Sarvam stream: buffers ~250 ms, sends base64 PCM audio_input, emits finals, ends cleanly', async () => {
  const s = new SarvamStream({ WebSocketImpl: FakeWs, url: 'wss://x' });
  const ws = FakeWs.last;
  assert.ok('Api-Subscription-Key' in ws.opts.headers);
  const finals = [];
  s.on('final', (t) => finals.push(t));
  // 13 Twilio frames of 20 ms (160 bytes) = 260 ms -> one message of 2080 µ-law bytes.
  for (let i = 0; i < 13; i++) s.send(Buffer.alloc(160, 0xff));
  ws.doOpen();
  assert.equal(ws.sent.length, 1);
  assert.equal(ws.sent[0].event, 'audio_input');
  assert.equal(Buffer.from(ws.sent[0].audio, 'base64').length, 2080 * 2);
  ws.emit('message', Buffer.from(JSON.stringify({ event: 'transcript.final', utterance_idx: 0, text: 'OTP bataiye' })));
  assert.deepEqual(finals, ['OTP bataiye']);
  s.close();
  assert.equal(ws.sent.at(-1).event, 'end');
  clearInterval(s.keepAlive);
});

test('Vertex: express mode uses the global endpoint; service account uses the regional one', () => {
  assert.equal(
    vertexEndpoint({ apiKey: 'k', model: 'gemini-3.8-flash' }),
    'https://aiplatform.googleapis.com/v1/publishers/google/models/gemini-3.8-flash:generateContent',
  );
  assert.equal(
    vertexEndpoint({ apiKey: '', project: 'p1', location: 'asia-south1', model: 'gemini-3.8-flash' }),
    'https://asia-south1-aiplatform.googleapis.com/v1/projects/p1/locations/asia-south1/publishers/google/models/gemini-3.8-flash:generateContent',
  );
});

test('Vertex: request asks for JSON with the system prompt and a thinking level', () => {
  const body = vertexBody('SYS', 'USER', { thinkingLevel: 'LOW' });
  assert.equal(body.generationConfig.responseMimeType, 'application/json');
  assert.equal(body.generationConfig.thinkingConfig.thinkingLevel, 'LOW');
  assert.equal(body.systemInstruction.parts[0].text, 'SYS');
  assert.equal(body.contents[0].parts[0].text, 'USER');
  assert.equal(body.generationConfig.thinkingBudget, undefined);
});

test('Vertex: response text skips thought parts and parses into the judge result', () => {
  const text = vertexText(fixture('vertex-response.json'));
  const r = _internal.clampResult(_internal.extractJson(text));
  assert.equal(r.risk, 91);
  assert.equal(r.verdict, 'scam');
  assert.equal(r.scamType, 'Bank OTP / card fraud');
  assert.match(r.parentMessageHi, /OTP/);
  assert.throws(() => vertexText({ promptFeedback: { blockReason: 'SAFETY' } }), /SAFETY/);
  assert.throws(() => vertexText({ candidates: [{ content: { parts: [] }, finishReason: 'MAX_TOKENS' }] }), /MAX_TOKENS/);
});

test('Vertex: HTTP errors surface so the rules take over', async () => {
  const { config } = await import('../src/config.js');
  const saved = { ...config.vertex };
  config.vertex.apiKey = 'test-key';
  try {
    const fetchImpl = async () => new Response('quota', { status: 429 });
    await assert.rejects(judgeWithVertex('s', 'u', { fetchImpl }), /Vertex HTTP 429/);
    let seen;
    const ok = async (url, init) => { seen = { url, init }; return new Response(JSON.stringify(fixture('vertex-response.json')), { status: 200 }); };
    const text = await judgeWithVertex('s', 'u', { fetchImpl: ok });
    assert.match(text, /"risk": 91/);
    assert.equal(seen.init.headers['x-goog-api-key'], 'test-key');
  } finally {
    Object.assign(config.vertex, saved);
  }
});

test('Vertex: a service-account JSON signs in once, then calls the regional endpoint', async () => {
  const { generateKeyPairSync, createVerify } = await import('node:crypto');
  const { config } = await import('../src/config.js');
  const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const saved = { ...config.vertex };
  Object.assign(config.vertex, {
    apiKey: '', project: 'p1', location: 'asia-south1', url: '',
    serviceAccount: { client_email: 'k@p1.iam', private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }) },
  });
  const calls = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, init });
    if (url === 'https://oauth2.googleapis.com/token') return Response.json({ access_token: 'tok', expires_in: 3600 });
    return Response.json(fixture('vertex-response.json'));
  };
  try {
    await judgeWithVertex('s', 'u', { fetchImpl });
    await judgeWithVertex('s', 'u', { fetchImpl });
  } finally {
    Object.assign(config.vertex, saved);
  }
  assert.equal(calls.length, 3); // one sign-in, two judgements
  const jwt = new URLSearchParams(calls[0].init.body).get('assertion').split('.');
  assert.ok(createVerify('RSA-SHA256').update(`${jwt[0]}.${jwt[1]}`).verify(publicKey, jwt[2], 'base64url'));
  assert.equal(JSON.parse(Buffer.from(jwt[1], 'base64url')).iss, 'k@p1.iam');
  assert.match(calls[1].url, /^https:\/\/asia-south1-aiplatform\.googleapis\.com\/v1\/projects\/p1\//);
  assert.equal(calls[1].init.headers.authorization, 'Bearer tok');
});

const tone = (ms, amp) => Buffer.from(Array.from({ length: ms * 8 }, (_, i) => linearToMulaw(amp * Math.sin(i / 3))));

test('Gemini speech-to-text: silence and line noise are never sent', async () => {
  const { GeminiStream } = await import('../src/stt/gemini.js');
  let asked = 0;
  const s = new GeminiStream({ transcribe: async () => { asked++; return 'invented'; } });
  s.send(Buffer.alloc(8 * 20_000, 0xff));
  s.send(tone(20_000, 120));
  s.send(tone(100, 8000)); // a click
  s.send(Buffer.alloc(8 * 5_000, 0xff));
  s.close();
  await s.order;
  assert.equal(asked, 0);
});

test('Gemini speech-to-text: pieces end at pauses, stay in order, and one failure does not stop the rest', async () => {
  const { GeminiStream } = await import('../src/stt/gemini.js');
  const pieces = [];
  const s = new GeminiStream({
    transcribe: async (audio) => {
      const n = pieces.push(audio.length / 8);
      await new Promise((r) => setTimeout(r, n === 1 ? 40 : 1)); // the first answer is the slowest
      if (n === 2) throw new Error('quota');
      return `piece ${n}`;
    },
  });
  const seen = [];
  s.on('final', (t) => seen.push(t));
  s.on('error', (e) => seen.push(e.message));
  const speech = Buffer.concat([tone(4_000, 6000), Buffer.alloc(8 * 1_000, 0xff), tone(12_000, 6000)]);
  for (let i = 0; i < speech.length; i += 160) s.send(speech.subarray(i, i + 160)); // as Twilio sends it
  s.close();
  await s.order;
  assert.deepEqual(seen, ['piece 1', 'quota', 'piece 3']);
  assert.ok(pieces.every((ms) => ms <= 8_000), pieces.join());
});

test('Gemini speech-to-text: audio goes out as an 8 kHz WAV', async () => {
  const { wav } = await import('../src/stt/gemini.js');
  const w = wav(Buffer.alloc(800, 0xff));
  assert.equal(w.toString('latin1', 0, 4) + w.toString('latin1', 8, 16), 'RIFFWAVEfmt ');
  assert.equal(w.readUInt32LE(24), 8000);
  assert.equal(w.length, 44 + 1600);
});
