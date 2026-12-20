// Handles the live audio stream Twilio opens for each protected call.
// Docs: https://www.twilio.com/docs/voice/media-streams/websocket-messages
// Twilio sends JSON messages: connected -> start -> media (base64 µ-law, 8 kHz) ... -> stop.
// With <Connect><Stream> (bidirectional) we can send media back: the warning beeps.
import { CallSession } from './analyzer/session.js';
import { createStt } from './stt/index.js';
import { guard } from './guardian.js';
import { publish } from './hub.js';
import { features } from './config.js';

/**
 * @param {import('ws').WebSocket} ws
 * @param {import('./calls.js').CallRegistry} [registry] pairs the stream with an app-protected call
 * @param {{createStt?: () => import('node:events').EventEmitter & {send(b:Buffer):void, close():void}}} [opts]
 */
export function handleTwilioStream(ws, registry, opts = {}) {
  let session = null;
  let rec = null;
  let stt = null;
  let streamSid = null;
  const makeStt = opts.createStt || (features.stt ? createStt : null);

  const playIntoCall = (mulaw) => {
    if (!streamSid || ws.readyState !== 1) return;
    ws.send(JSON.stringify({ event: 'media', streamSid, media: { payload: mulaw.toString('base64') } }));
  };

  const stop = () => {
    stt?.close();
    stt = null;
    if (!session) return;
    session.playIntoCall = null;
    if (registry) registry.twilioStopped(rec, session);
    else if (!session.endedAt) session.end();
    session = null;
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
        if (registry) {
          const paired = registry.pairTwilio({ from: params.from, callSid: msg.start.callSid });
          session = paired.session;
          rec = paired.rec;
          session.playIntoCall = playIntoCall;
        } else {
          session = guard(new CallSession({ source: 'call', label: params.from ? `Call via ${params.from}` : 'Live call' }), { playIntoCall });
        }
        session.emit('update', session.snapshot());

        if (!makeStt) {
          publish({ type: 'warning', message: 'Speech-to-text key is not set (SARVAM_API_KEY or DEEPGRAM_API_KEY), so live calls cannot be transcribed.' });
          break;
        }
        stt = makeStt();
        const s = session;
        stt.on('final', (text) => s.addText(text));
        stt.on('interim', (text) => publish({ type: 'interim', id: s.id, text }));
        stt.on('error', (err) => publish({ type: 'warning', message: `Speech-to-text error: ${err.message}` }));
        break;
      }
      case 'media': {
        if (stt && msg.media?.payload) stt.send(Buffer.from(msg.media.payload, 'base64'));
        break;
      }
      case 'stop': {
        stop();
        break;
      }
      default:
        break;
    }
  });

  ws.on('close', stop);
}
