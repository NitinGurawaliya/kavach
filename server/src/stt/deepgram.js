// Live speech-to-text with Deepgram's streaming API.
// Takes raw 8 kHz µ-law audio from the phone call and emits finished sentences.
import { EventEmitter } from 'node:events';
import WebSocket from 'ws';
import { config } from '../config.js';

export class DeepgramStream extends EventEmitter {
  constructor() {
    super();
    const params = new URLSearchParams({
      model: config.deepgram.model,
      language: config.deepgram.language,
      encoding: 'mulaw',
      sample_rate: '8000',
      channels: '1',
      punctuate: 'true',
      smart_format: 'true',
      interim_results: 'true',
      endpointing: '300',
      utterance_end_ms: '1000',
      vad_events: 'true',
    });
    this.ws = new WebSocket(`wss://api.deepgram.com/v1/listen?${params}`, {
      headers: { Authorization: `Token ${config.deepgram.apiKey}` },
    });
    this.queue = [];
    this.open = false;

    this.ws.on('open', () => {
      this.open = true;
      for (const chunk of this.queue) this.ws.send(chunk);
      this.queue = [];
      // Deepgram closes idle streams; keep it alive through long silences.
      this.keepAlive = setInterval(() => {
        if (this.ws.readyState === WebSocket.OPEN) this.ws.send(JSON.stringify({ type: 'KeepAlive' }));
      }, 5000);
    });

    this.ws.on('message', (raw) => {
      let msg;
      try {
        msg = JSON.parse(raw.toString());
      } catch {
        return;
      }
      if (msg.type !== 'Results') return;
      const text = msg.channel?.alternatives?.[0]?.transcript || '';
      if (!text) return;
      if (msg.is_final) this.emit('final', text);
      else this.emit('interim', text);
    });

    this.ws.on('error', (err) => this.emit('error', err));
    this.ws.on('close', (code, reason) => {
      clearInterval(this.keepAlive);
      this.emit('close', code, reason?.toString());
    });
  }

  /** @param {Buffer} mulawChunk */
  send(mulawChunk) {
    if (this.open && this.ws.readyState === WebSocket.OPEN) this.ws.send(mulawChunk);
    else if (this.queue.length < 500) this.queue.push(mulawChunk);
  }

  close() {
    clearInterval(this.keepAlive);
    if (this.ws.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify({ type: 'CloseStream' }));
      setTimeout(() => this.ws.close(), 1500);
    }
  }
}
