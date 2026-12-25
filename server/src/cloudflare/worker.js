// Kavach on Cloudflare: a Worker passes every request to one Durable Object, which holds the live
// calls in memory and the families in its SQLite database. Pages in public/ are served by
// Cloudflare directly (see "assets" in wrangler.jsonc).
import http from 'node:http';
import { DurableObject } from 'cloudflare:workers';
import { handleAsNodeRequest } from 'cloudflare:node';
import { createKavach, signupLimits } from '../app.js';
import { resetHub } from '../hub.js';
import { resetDevices } from '../devices.js';
import { useSamples } from '../demo.js';
import { SqlFamilyStore, SqlRateLimiter } from './sql.js';
import { WorkerSocket } from './websocket.js';
import bankOtp from '../../samples/bank-otp.json';
import digitalArrest from '../../samples/digital-arrest.json';
import digitalArrestOtp from '../../samples/digital-arrest-otp.json';
import electricity from '../../samples/electricity-anydesk.json';
import clinic from '../../samples/genuine-clinic.json';
import delivery from '../../samples/genuine-delivery.json';

useSamples([bankOtp, digitalArrest, digitalArrestOtp, electricity, clinic, delivery]);

const PORT = 8080; // only a routing key inside this Worker
const KEEP_HISTORY_MS = 24 * 3_600_000;
const ALARM_MS = 50_000;

let current = null; // the Express app of the live Durable Object
http.createServer((req, res) => current(req, res)).listen(PORT);

export class KavachServer extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    resetHub();
    resetDevices();
    const { sql } = ctx.storage;
    this.kavach = createKavach({
      store: new SqlFamilyStore(sql),
      limits: signupLimits((name, max, windowMs) => new SqlRateLimiter(sql, name, max, windowMs)),
      clientIp: (req) => req.headers['cf-connecting-ip'] || 'unknown', // set by Cloudflare
    });
    current = this.kavach.app;
  }

  async fetch(request) {
    const url = new URL(request.url);
    if (request.headers.get('upgrade')?.toLowerCase() === 'websocket') {
      const result = this.kavach.openSocket(url);
      if (!result.accept) return new Response(null, { status: result.status });
      const { 0: client, 1: server } = new WebSocketPair();
      server.accept();
      result.accept(new WorkerSocket(server));
      return new Response(null, { status: 101, webSocket: client });
    }

    // Never trust these from outside: links and Twilio signatures are built from them.
    const headers = new Headers(request.headers);
    headers.set('host', url.host);
    headers.set('x-forwarded-proto', url.protocol.slice(0, -1));
    headers.delete('x-forwarded-host');
    const response = await handleAsNodeRequest(PORT, new Request(request, { headers }));
    await this.stayAwake();
    return response;
  }

  // Call history and transcripts are only in memory, on purpose. Cloudflare clears the memory of an
  // idle object, so stay awake for 24 h after the last call: long enough for the family to look.
  async stayAwake() {
    if (Date.now() - this.kavach.state.lastActivity > KEEP_HISTORY_MS) {
      clearInterval(this.timer);
      this.timer = null;
      return;
    }
    this.timer ??= setInterval(() => {}, 30_000); // a pending timer rules out hibernation
    if ((await this.ctx.storage.getAlarm()) === null) await this.ctx.storage.setAlarm(Date.now() + ALARM_MS);
  }

  async alarm() {
    await this.stayAwake();
  }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname.startsWith('/f/') && request.method === 'GET') {
      return env.ASSETS.fetch(new Request(new URL('/family', url)));
    }
    const id = env.KAVACH.idFromName('main');
    return env.KAVACH.get(id, { locationHint: 'apac' }).fetch(request);
  },
};
