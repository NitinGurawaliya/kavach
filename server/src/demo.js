// Demo mode: replays a sample call line by line, as if it were happening live.
// Lets you show (and test) the whole flow without a phone line.
import { readFileSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { CallSession } from './analyzer/session.js';
import { guard } from './guardian.js';

const SAMPLES_DIR = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'samples');

export function listSamples() {
  return readdirSync(SAMPLES_DIR)
    .filter((f) => f.endsWith('.json'))
    .map((f) => {
      const s = JSON.parse(readFileSync(path.join(SAMPLES_DIR, f), 'utf8'));
      return { id: s.id, title: s.title };
    });
}

export function loadSample(id) {
  const safe = String(id).replace(/[^a-z0-9-]/gi, '');
  return JSON.parse(readFileSync(path.join(SAMPLES_DIR, `${safe}.json`), 'utf8'));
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
  const session = new CallSession({ source: 'demo', label: `Demo: ${sample.title}`, useLlm: opts.useLlm, judge: opts.judge });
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
