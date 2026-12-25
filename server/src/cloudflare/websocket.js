// Gives Cloudflare WebSockets the parts of the `ws` package's interface that Kavach uses.
// wrangler.jsonc aliases `ws` to this file, so the speech-to-text clients work unchanged.
import { EventEmitter } from 'node:events';

const MAX_MESSAGE = 256 * 1024;
const [CONNECTING, OPEN, CLOSED] = [0, 1, 3];

/** An already accepted server-side socket. */
export class WorkerSocket extends EventEmitter {
  constructor(socket) {
    super();
    this.readyState = CONNECTING;
    if (socket) this._attach(socket);
  }

  _attach(socket) {
    this.socket = socket;
    this.readyState = OPEN;
    socket.binaryType = 'arraybuffer';
    socket.addEventListener('message', ({ data }) => {
      if (this.readyState !== OPEN) return;
      if ((data.length ?? data.byteLength) > MAX_MESSAGE) this.close(1009, 'message too big');
      else this.emit('message', typeof data === 'string' ? data : Buffer.from(data));
    });
    socket.addEventListener('close', (e) => this._closed(e.code, e.reason));
    socket.addEventListener('error', () => this._closed(1006, ''));
  }

  _closed(code, reason) {
    if (this.readyState === CLOSED) return;
    this.readyState = CLOSED;
    try {
      this.socket?.close();
    } catch {
      /* already closed */
    }
    this.emit('close', code, reason);
  }

  send(data) {
    if (this.readyState !== OPEN) return;
    try {
      this.socket.send(data);
    } catch {
      this._closed(1006, '');
    }
  }

  close(code = 1000, reason = '') {
    if (this.readyState === CLOSED) return;
    this.readyState = CLOSED;
    try {
      this.socket?.close(code, reason);
    } catch {
      /* already closed */
    }
    queueMicrotask(() => this.emit('close', code, reason));
  }
}

/** Outgoing connection: new WebSocket(url, {headers}), as in `ws`. */
export default class WebSocket extends WorkerSocket {
  static CONNECTING = CONNECTING;
  static OPEN = OPEN;
  static CLOSED = CLOSED;

  constructor(url, { headers = {} } = {}) {
    super(null);
    this._connect(url.replace(/^ws/, 'http'), headers).catch((err) => {
      if (this.readyState === CLOSED) return;
      this.emit('error', err);
      this._closed(1006, '');
    });
  }

  async _connect(url, headers) {
    const res = await fetch(url, { headers: { ...headers, Upgrade: 'websocket' } });
    if (!res.webSocket) throw new Error(`WebSocket connection refused (HTTP ${res.status})`);
    res.webSocket.accept();
    if (this.readyState === CLOSED) {
      res.webSocket.close();
      return;
    }
    this._attach(res.webSocket);
    this.emit('open');
  }
}
