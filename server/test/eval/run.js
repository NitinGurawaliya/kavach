// npm run eval: plays realistic scam and genuine calls to the real AI judge (needs its key; costs a few paise).
// Scams must be cut. Genuine calls must never be cut, and should not even warn.
import { readFileSync } from 'node:fs';
import { CallSession } from '../../src/analyzer/session.js';
import { autoCutDecision } from '../../src/analyzer/autocut.js';

const calls = JSON.parse(readFileSync(new URL('./calls.json', import.meta.url), 'utf8'));
const times = [];

async function play({ expect, name, lines }) {
  const s = new CallSession();
  let cutAt = 0;
  let early = false;
  s.on('update', (snap) => { if (!cutAt && autoCutDecision(snap).cut) cutAt = snap.lines.length; });
  for (const [i, line] of lines.entries()) {
    s.addText(line);
    const t = Date.now();
    await s.settle();
    times.push(Date.now() - t);
    if (expect === 'scam' && i === 0 && cutAt) early = true;
  }
  const r = s.snapshot();
  const ok = expect === 'scam' ? cutAt > 0 : !cutAt && r.level === 'safe';
  const ignored = r.events.filter((e) => e.kind === 'ai').length;
  console.log(`${ok ? 'ok  ' : 'BAD '} ${expect.padEnd(8)} ${name.padEnd(36)} risk ${String(r.aiRisk).padStart(3)} ${r.level.padEnd(8)}${cutAt ? `cut at line ${cutAt}/${lines.length}` : ''}${early ? ' (early)' : ''}${ignored ? ` ignored quotes: ${ignored}` : ''}${r.aiError ? ` error: ${r.aiError}` : ''}`);
  if (!ok) console.log('     ', r.familySummary, JSON.stringify(r.redFlags));
  return ok;
}

const queue = [...calls];
const results = [];
await Promise.all(Array.from({ length: 4 }, async () => { while (queue.length) results.push(await play(queue.shift())); }));
times.sort((a, b) => a - b);
console.log(`${results.filter(Boolean).length}/${results.length} right. AI answer: median ${times[times.length >> 1]} ms, slowest ${times.at(-1)} ms`);
process.exit(results.every(Boolean) ? 0 : 1);
