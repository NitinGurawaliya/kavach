// Run a sample call in the terminal and print how the risk builds up.
//   npm run simulate -- digital-arrest
//   npm run simulate -- all
import { CallSession } from './analyzer/session.js';
import { listSamples, loadSample } from './demo.js';
import { familyMessage, parentMessage } from './alerts.js';

async function run(id) {
  const sample = loadSample(id);
  const session = new CallSession({ source: 'demo', label: sample.title });
  console.log(`\n=== ${sample.title} ===`);
  let levelChange = null;
  session.on('level', (level) => (levelChange = level));
  for (const line of sample.lines) {
    session.addText(line.text, line.speaker);
    const s = session.snapshot();
    console.log(`[${String(s.risk).padStart(3)}%] ${line.speaker}: ${line.text}`);
    if (levelChange) console.log(`   >>> level is now ${levelChange.toUpperCase()}`);
    levelChange = null;
  }
  await session.settle();
  const s = session.snapshot();
  console.log(`Final: ${s.level.toUpperCase()} ${s.risk}%  type: ${s.scamType || '-'}  (rules ${s.ruleScore}, AI ${s.aiRisk ?? 'off'})`);
  for (const h of s.ruleHits) console.log(`   - ${h.label}: "${h.match}"`);
  if (s.level === 'scam') {
    console.log('\nWould send to parent:\n' + parentMessage(s));
    console.log('\nWould send to family:\n' + familyMessage(s));
  }
  return s;
}

const arg = process.argv[2] || 'all';
const ids = arg === 'all' ? listSamples().map((s) => s.id) : [arg];
for (const id of ids) await run(id);
