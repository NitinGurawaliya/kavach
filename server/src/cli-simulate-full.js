// npm run simulate:full [-- sample-id]
// Runs a real Kavach server in-process (temporary data dir, fake speech-to-text) and
// plays the whole app + Twilio flow against it.
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { once } from 'node:events';

process.env.PORT = '0';
process.env.DATA_DIR = mkdtempSync(path.join(tmpdir(), 'kavach-sim-'));
process.env.KAVACH_LINE_NUMBER ||= '+15550001111';
process.env.PUBLIC_URL = '';
// Blank (not deleted, or .env would fill it back in): the made-up numbers must never get real messages.
process.env.TWILIO_ACCOUNT_SID = '';
process.env.TWILIO_AUTH_TOKEN = 'simulated';

const { server, _setSttFactory } = await import('./server.js');
const { makeFakeSttFactory, simulateFullFlow } = await import('./simulate-full.js');
if (!server.listening) await once(server, 'listening');
const base = `http://127.0.0.1:${server.address().port}`;
const { factory, state } = makeFakeSttFactory();
_setSttFactory(factory);

const sample = process.argv[2] || 'digital-arrest-otp';
console.log(`\n=== Kavach full flow: ${sample} ===\n`);
await simulateFullFlow({ base, sttState: state, sample, log: (l) => console.log(l), lineDelayMs: 400 });
server.close();
process.exit(0);
