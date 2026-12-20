// Handles the live audio stream Twilio opens for each protected call.
// Twilio sends JSON messages: connected -> start -> media (base64 µ-law) ... -> stop.
import { CallSession } from './analyzer/session.js';
import { createStt } from './stt/index.js';
import { guard } from './guardian.js';
import { publish } from './hub.js';
import { features } from './config.js';

export function handleTwilioStream(ws) {
  let session = null;
  let stt = null;
  let streamSid = null;

  const playIntoCall = (mulaw) => {
    if (!streamSid || ws.readyState !== 1) return;
    ws.send(JSON.stringify({ event: 'media', streamSid, media: { payload: mulaw.toString('base64') } }));
  };

  ws.on('message', (raw) => {
    let msg;
    try {
      msg = JSON.parse(raw.toString());
    } catch {
      return;
    }

    switch (msg.event) {
      case 'start': {
        streamSid = msg.start.streamSid;
        const params = msg.start.customParameters || {};
        session = guard(new CallSession({ source: 'call', label: params.from ? `Call via ${params.from}` : 'Live call' }), {
          playIntoCall,
        });
        session.emit('update', session.snapshot());

        if (!features.stt) {
          publish({ type: 'warning', message: 'Speech-to-text key is not set (SARVAM_API_KEY or DEEPGRAM_API_KEY), so live calls cannot be transcribed.' });
          break;
        }
        stt = createStt();
        stt.on('final', (text) => session.addText(text));
        stt.on('interim', (text) => publish({ type: 'interim', id: session.id, text }));
        stt.on('error', (err) => publish({ type: 'warning', message: `Speech-to-text error: ${err.message}` }));
        break;
      }
      case 'media': {
        if (stt && msg.media?.payload) stt.send(Buffer.from(msg.media.payload, 'base64'));
        break;
      }
      case 'stop': {
        stt?.close();
        session?.end();
        break;
      }
      default:
        break;
    }
  });

  ws.on('close', () => {
    stt?.close();
    if (session && !session.endedAt) session.end();
  });
}
