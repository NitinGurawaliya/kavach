// Live speech-to-text with Sarvam's Realtime streaming API (saaras:v4).
// Docs: https://docs.sarvam.ai/api-reference/speech-to-text/transcribe/realtime/ws.md
// Same interface as DeepgramStream: send(mulawBuffer), events final / interim / error / close.
import { EventEmitter } from 'node:events';
import WebSocket from 'ws';
import { config } from '../config.js';
import { mulawToLinear } from '../audio/mulaw.js';

/** Twilio µ-law bytes -> 16-bit little-endian PCM bytes (same sample rate). */
export function mulawToPcm16(mulaw) {
  const out = Buffer.alloc(mulaw.length * 2);
  for (let i = 0; i < mulaw.length; i++) out.writeInt16LE(mulawToLinear(mulaw[i]), i * 2);
  return out;
}

/** Build the connection URL. 8 kHz is set on the connection, as the docs require. */
export function sarvamUrl(opts = config.sarvam) {
  const params = new URLSearchParams({
    language_code: opts.language,
    model: opts.model,
    mode: opts.mode,
    sample_rate: '8000',
    encoding: opts.encoding === 'mulaw' ? 'mulaw' : 'linear16',
    stream_type: opts.streamType,
  });
  return `${opts.url}?${params}`;
}

/**
 * Turn one server message into what the rest of Kavach cares about.
 * @returns {{kind:'final'|'interim'|'error'|'ignore', text?:string, fatal?:boolean, code?:string}}
 */
export function parseSarvamMessage(raw) {
  let msg;
  try {
    msg = typeof raw === 'string' ? JSON.parse(raw) : JSON.parse(raw.toString());
  } catch {
    return { kind: 'ignore' };
  }
  switch (msg.event) {
    case 'transcript.final':
      return msg.text && msg.text.trim() ? { kind: 'final', text: msg.text.trim() } : { kind: 'ignore' };
    case 'transcript.partial':
      return msg.text && msg.text.trim() ? { kind: 'interim', text: msg.text.trim() } : { kind: 'ignore' };
    case 'error':
      return { kind: 'error', text: `${msg.code || 'error'}: ${msg.message || ''}`.trim(), fatal: Boolean(msg.is_fatal), code: msg.code };
    default:
      // session.begin, vad.speech_start / vad.speech_end, pong, config.updated, session.end
      return { kind: 'ignore' };
  }
}

const CHUNK_MS = 250; // send ~250 ms per message (8000 Hz * 0.25 s = 2000 µ-law bytes)

export class SarvamStream extends EventEmitter {
  /** @param {{WebSocketImpl?: typeof WebSocket, url?: string}} [opts] */
  constructor(opts = {}) {
    super();
    const WS = opts.WebSocketImpl || WebSocket;
    this.encoding = config.sarvam.encoding === 'mulaw' ? 'mulaw' : 'linear16';
    this.pending = [];
    this.pendingBytes = 0;
    this.queue = [];
    this.open = false;
    this.chunkBytes = Math.round((8000 * CHUNK_MS) / 1000);

    this.ws = new WS(opts.url || sarvamUrl(), {
      headers: { 'Api-Subscription-Key': config.sarvam.apiKey },
    });

    this.ws.on('open', () => {
      this.open = true;
      for (const m of this.queue) this.ws.send(m);
      this.queue = [];
      // The API closes after 60 s without audio; a ping keeps a silent hold alive.
      this.keepAlive = setInterval(() => {
        if (this.ws.readyState === WebSocket.OPEN) this.ws.send(JSON.stringify({ event: 'ping' }));
      }, 20000);
    });

    this.ws.on('message', (raw) => {
      const r = parseSarvamMessage(raw);
      if (r.kind === 'final') this.emit('final', r.text);
      else if (r.kind === 'interim') this.emit('interim', r.text);
      else if (r.kind === 'error') this.emit('error', new Error(`Sarvam ${r.text}`));
    });

    this.ws.on('error', (err) => this.emit('error', err));
    this.ws.on('close', (code, reason) => {
      clearInterval(this.keepAlive);
      this.emit('close', code, reason?.toString());
    });
  }

  _sendJson(obj) {
    const m = JSON.stringify(obj);
    if (this.open && this.ws.readyState === WebSocket.OPEN) this.ws.send(m);
    else if (this.queue.length < 200) this.queue.push(m);
  }

  _flushAudio() {
    if (!this.pendingBytes) return;
    const mulaw = Buffer.concat(this.pending);
    this.pending = [];
    this.pendingBytes = 0;
    const audio = this.encoding === 'mulaw' ? mulaw : mulawToPcm16(mulaw);
    this._sendJson({ event: 'audio_input', audio: audio.toString('base64') });
  }

  /** @param {Buffer} mulawChunk raw 8 kHz µ-law from Twilio (usually 20 ms = 160 bytes) */
  send(mulawChunk) {
    this.pending.push(mulawChunk);
    this.pendingBytes += mulawChunk.length;
    if (this.pendingBytes >= this.chunkBytes) this._flushAudio();
  }

  close() {
    clearInterval(this.keepAlive);
    this._flushAudio();
    if (this.ws.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify({ event: 'end' }));
      // Give the server a moment to send the last final transcript.
      setTimeout(() => this.ws.close(), 1500);
    }
  }
}
