// Demo mode: replays a sample call line by line, as if it were happening live.
// Lets you show (and test) the whole flow without a phone line.
import { readFileSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { CallSession } from './analyzer/session.js';
import { judgeTranscript } from './analyzer/llm.js';
import { guard } from './guardian.js';

let samples = null;

/** Cloudflare has no samples folder on disk, so it passes the sample calls in. */
export function useSamples(list) {
  samples = list;
}

function allSamples() {
  if (!samples) {
    const dir = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'samples');
    samples = readdirSync(dir)
      .filter((f) => f.endsWith('.json'))
      .map((f) => JSON.parse(readFileSync(path.join(dir, f), 'utf8')));
  }
  return samples;
}

export function listSamples() {
  return allSamples().map((s) => ({ id: s.id, title: s.title }));
}

export function loadSample(id) {
  const sample = allSamples().find((s) => s.id === id);
  if (!sample) throw new Error(`no sample call "${id}"`);
  return sample;
}

// The scripts never change, so each answer is bought once and public demos can show the real AI judge.
const answers = new Map();
async function rememberingJudge(script, opts) {
  if (!answers.has(script)) {
    if (answers.size > 200) answers.clear();
    answers.set(script, await judgeTranscript(script, opts));
  }
  return answers.get(script);
}

const wait = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * @param {string} id sample id
 * @param {object} [opts]
 * @param {number} [opts.speed] 1 = real pace, 0 = no waiting
 * @param {boolean} [opts.sendAlerts] really send WhatsApp/SMS during the demo
 * @param {boolean} [opts.useLlm]
 * @param {(text:string)=>Promise<object>} [opts.judge]
 */
export async function runDemo(id, opts = {}) {
  const sample = loadSample(id);
  const speed = opts.speed ?? 1;
  const session = new CallSession({ source: 'demo', label: `Demo: ${sample.title}`, useLlm: opts.useLlm, judge: opts.judge || rememberingJudge });
  guard(session, { sendAlerts: Boolean(opts.sendAlerts) });
  session.emit('update', session.snapshot());

  for (const line of sample.lines) {
    if (speed > 0) await wait((line.delayMs || 1500) * speed);
    session.addText(line.text, line.speaker);
  }
  await session.settle();
  session.end();
  return session.snapshot();
}
