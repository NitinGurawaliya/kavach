import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import express from 'express';
import { WebSocketServer } from 'ws';
import { config, features } from './config.js';
import { addDashboard } from './hub.js';
import { handleTwilioStream } from './twilio-media.js';
import { listSamples, runDemo } from './demo.js';

const app = express();
app.use(express.urlencoded({ extended: false }));
app.use(express.json());
app.use(express.static(path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'public')));

function escapeXml(s) {
  return String(s).replace(/[<>&'"]/g, (c) => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;', "'": '&apos;', '"': '&quot;' })[c]);
}

// Twilio calls this when someone dials (or merges a call into) the Kavach number.
// Kavach stays silent and opens a live audio stream to /media.
app.post('/voice', (req, res) => {
  const host = config.publicUrl ? new URL(config.publicUrl).host : req.headers.host;
  const from = req.body?.From || '';
  res.type('text/xml').send(
    `<?xml version="1.0" encoding="UTF-8"?>
<Response>
  <Connect>
    <Stream url="wss://${host}/media">
      <Parameter name="from" value="${escapeXml(from)}" />
    </Stream>
  </Connect>
</Response>`,
  );
});

app.get('/api/status', (_req, res) => {
  res.json({
    speechToText: features.stt,
    aiJudge: features.llm,
    alerts: features.alerts ? config.twilio.channel : 'dry-run',
    parent: config.family.parentName,
    family: config.family.contacts.map((c) => c.name),
    thresholds: config.thresholds,
  });
});

app.get('/api/samples', (_req, res) => res.json(listSamples()));

app.post('/api/demo/:id', (req, res) => {
  const sendAlerts = req.query.alerts === '1';
  runDemo(req.params.id, { sendAlerts }).catch((err) => console.error('demo failed:', err));
  res.json({ started: req.params.id, sendAlerts });
});

const server = http.createServer(app);
const wss = new WebSocketServer({ noServer: true });

server.on('upgrade', (req, socket, head) => {
  const { pathname } = new URL(req.url, 'http://localhost');
  if (pathname === '/media' || pathname === '/live') {
    wss.handleUpgrade(req, socket, head, (ws) => {
      if (pathname === '/media') handleTwilioStream(ws);
      else addDashboard(ws);
    });
  } else {
    socket.destroy();
  }
});

server.listen(config.port, () => {
  console.log(`Kavach listening on http://localhost:${config.port}`);
  console.log(`  speech-to-text: ${features.stt ? 'on' : 'OFF (set DEEPGRAM_API_KEY)'}`);
  console.log(`  AI judge:       ${features.llm ? 'on' : 'OFF (rules only; set ANTHROPIC_API_KEY)'}`);
  console.log(`  alerts:         ${features.alerts ? config.twilio.channel : 'dry-run (set Twilio keys)'}`);
  if (config.publicUrl) console.log(`  Twilio voice webhook: ${config.publicUrl}/voice`);
});

export { app, server };
