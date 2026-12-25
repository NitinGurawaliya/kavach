// Runs Kavach as a normal Node server (local use, a VM, Render). For Cloudflare see src/cloudflare/.
import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import express from 'express';
import { WebSocketServer } from 'ws';
import { config, features } from './config.js';
import { FamilyStore } from './store.js';
import { createKavach } from './app.js';

const PUBLIC_DIR = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'public');

export const store = new FamilyStore(config.dataDir);
const kavach = createKavach({ store });
export const { registry } = kavach;
/** Tests: replace speech-to-text for Twilio streams with a fake. */
export function _setSttFactory(fn) {
  kavach.state.sttFactory = fn;
}

const app = express();
app.use(express.static(PUBLIC_DIR));
app.get('/f/:familyId', (_req, res) => res.sendFile(path.join(PUBLIC_DIR, 'family.html')));
app.use(kavach.app);

const server = http.createServer(app);
const wss = new WebSocketServer({ noServer: true, maxPayload: 256 * 1024 });

server.on('upgrade', (req, socket, head) => {
  const result = kavach.openSocket(new URL(req.url, 'http://localhost'));
  if (!result.accept) {
    if (result.status === 401) socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n');
    socket.destroy();
    return;
  }
  wss.handleUpgrade(req, socket, head, result.accept);
});

server.listen(config.port, () => {
  console.log(`Kavach listening on http://localhost:${server.address().port}`);
  console.log(`  speech-to-text: ${features.stt ? config.sttProvider : `OFF (set ${{ deepgram: 'DEEPGRAM_API_KEY', gemini: 'the Vertex key' }[config.sttProvider] || 'SARVAM_API_KEY'})`}`);
  console.log(`  AI judge:       ${features.llm ? config.llmProvider : 'OFF (rules only; set VERTEX_API_KEY or service account)'}`);
  console.log(`  families:       ${store.families.length} registered (${store.file || 'memory'})`);
  if (!config.kavachLineNumber) console.log('  KAVACH_LINE_NUMBER is not set: the app cannot merge calls.');
  console.log(`  alerts:         ${features.alerts ? config.twilio.channel : 'dry-run (set Twilio keys)'}`);
  if (!config.adminKey) console.log('  ADMIN_KEY is not set: the main dashboard shows demo calls only.');
  if (!config.twilio.authToken) console.log('  TWILIO_AUTH_TOKEN is not set: calls to /voice are rejected.');
  if (config.publicUrl) console.log(`  Twilio voice webhook: ${config.publicUrl}/voice`);
});

export { app, server, config };
