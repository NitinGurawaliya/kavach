// Guards for the public endpoints: Twilio request signatures, one-time stream tokens,
// the admin key for the main dashboard, and simple in-memory rate limits.
import { createHmac, randomBytes, timingSafeEqual } from 'node:crypto';
import { config } from './config.js';

export function safeEqual(a, b) {
  const x = Buffer.from(String(a || ''));
  const y = Buffer.from(String(b || ''));
  return x.length === y.length && x.length > 0 && timingSafeEqual(x, y);
}

// ---------- Admin key ----------

/** False when ADMIN_KEY is not set: nobody is admin by default. */
export function isAdminKey(key) {
  return safeEqual(config.adminKey, key);
}

export function isAdminRequest(req) {
  const m = /^Bearer\s+(.+)$/i.exec(req.headers.authorization || '');
  return Boolean(m) && isAdminKey(m[1].trim());
}

// ---------- Twilio webhooks ----------

/** https://www.twilio.com/docs/usage/security#validating-requests */
export function twilioSignature(authToken, url, params = {}) {
  let data = url;
  for (const k of Object.keys(params).sort()) {
    const values = Array.isArray(params[k]) ? [...new Set(params[k])].sort() : [params[k]];
    for (const v of values) data += k + v;
  }
  return createHmac('sha1', authToken).update(data, 'utf8').digest('base64');
}

/** Express middleware: only Twilio (or someone holding the auth token) gets through. */
export function requireTwilio(req, res, next) {
  const { authToken } = config.twilio;
  const base = config.publicUrl || `${req.protocol}://${req.headers.host}`;
  const url = base + req.originalUrl;
  if (authToken && safeEqual(twilioSignature(authToken, url, req.body), req.headers['x-twilio-signature'])) return next();
  console.warn(
    authToken
      ? `[security] rejected ${req.path}: bad Twilio signature. If this was a real call, the webhook in Twilio must be exactly ${url}`
      : `[security] rejected ${req.path}: TWILIO_AUTH_TOKEN is not set, so the request cannot be verified`,
  );
  res.status(403).type('text/plain').send('Invalid Twilio signature');
}

// ---------- /media stream tokens ----------
// A verified /voice request gets a one-time token, which Twilio hands back in the stream's
// "start" message. (Twilio does not support query strings on <Stream url>.)

const STREAM_TOKEN_MS = 60_000;
const streamTokens = new Map(); // token -> {from, callSid, callId, expires}

export function issueStreamToken({ from = '', callSid = '', callId = '' }) {
  const now = Date.now();
  for (const [t, v] of streamTokens) if (v.expires < now) streamTokens.delete(t);
  const token = randomBytes(24).toString('hex');
  streamTokens.set(token, { from, callSid, callId, expires: now + STREAM_TOKEN_MS });
  return token;
}

/** @returns {{from:string, callSid:string, callId:string}|null} the verified call, once */
export function redeemStreamToken(token, callSid) {
  const v = streamTokens.get(String(token || ''));
  if (!v || v.expires < Date.now() || v.callSid !== String(callSid || '')) return null;
  streamTokens.delete(token);
  return v;
}

// ---------- Rate limits ----------

export class RateLimiter {
  constructor(max, windowMs) {
    this.max = max;
    this.windowMs = windowMs;
    this.hits = new Map(); // key -> timestamps
  }

  _recent(key, now) {
    return (this.hits.get(key) || []).filter((t) => now - t < this.windowMs);
  }

  allowed(key, now = Date.now()) {
    return this._recent(key, now).length < this.max;
  }

  add(key, now = Date.now()) {
    if (this.hits.size > 5000) {
      for (const k of this.hits.keys()) if (!this._recent(k, now).length) this.hits.delete(k);
    }
    this.hits.set(key, [...this._recent(key, now), now]);
  }
}
