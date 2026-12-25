// Gemini on Vertex AI, over REST generateContent.
// Docs: https://cloud.google.com/vertex-ai/generative-ai/docs/start/express-mode/overview
//       https://cloud.google.com/vertex-ai/generative-ai/docs/multimodal/control-generated-output
//       https://cloud.google.com/vertex-ai/generative-ai/docs/thinking
// Auth: VERTEX_API_KEY (express mode, global endpoint, x-goog-api-key header) or a
// service account: its JSON in VERTEX_SERVICE_ACCOUNT_JSON, or a file path in
// GOOGLE_APPLICATION_CREDENTIALS (+ VERTEX_PROJECT) via google-auth-library.
import { createSign } from 'node:crypto';
import { config } from '../config.js';

export function vertexEndpoint(v = config.vertex) {
  const model = encodeURIComponent(v.model);
  if (v.apiKey) {
    return `https://aiplatform.googleapis.com/v1/publishers/google/models/${model}:generateContent`;
  }
  if (v.url) return `${v.url}/${model}:generateContent`;
  const host = v.location === 'global' ? 'aiplatform.googleapis.com' : `${v.location}-aiplatform.googleapis.com`;
  return `https://${host}/v1/projects/${encodeURIComponent(v.project)}/locations/${v.location}/publishers/google/models/${model}:generateContent`;
}

export function vertexBody(system, user, v = config.vertex) {
  const generationConfig = {
    temperature: 0.2,
    maxOutputTokens: 1024,
    responseMimeType: 'application/json',
  };
  if (v.thinkingLevel) generationConfig.thinkingConfig = { thinkingLevel: v.thinkingLevel };
  return {
    systemInstruction: { parts: [{ text: system }] },
    contents: [{ role: 'user', parts: [{ text: user }] }],
    generationConfig,
  };
}

/** Pull the answer text out of a generateContent response (skipping thought parts). */
export function vertexText(data) {
  const cand = data?.candidates?.[0];
  if (!cand) {
    const reason = data?.promptFeedback?.blockReason;
    throw new Error(reason ? `Vertex blocked the prompt: ${reason}` : 'Vertex returned no candidates');
  }
  const parts = cand.content?.parts || [];
  const text = parts.filter((p) => !p.thought).map((p) => p.text || '').join('');
  if (!text) throw new Error(`Vertex returned no text (finishReason ${cand.finishReason || 'unknown'})`);
  return text;
}

const b64 = (value) => Buffer.from(JSON.stringify(value)).toString('base64url');

/** Signed request for an access token: https://developers.google.com/identity/protocols/oauth2/service-account */
export function serviceAccountJwt(sa, now = Math.floor(Date.now() / 1000)) {
  const claims = {
    iss: sa.client_email,
    scope: 'https://www.googleapis.com/auth/cloud-platform',
    aud: sa.token_uri || 'https://oauth2.googleapis.com/token',
    iat: now,
    exp: now + 3600,
  };
  const unsigned = `${b64({ alg: 'RS256', typ: 'JWT', kid: sa.private_key_id })}.${b64(claims)}`;
  return `${unsigned}.${createSign('RSA-SHA256').update(unsigned).sign(sa.private_key, 'base64url')}`;
}

let cached = { token: '', expires: 0 };
async function serviceAccountToken(sa, doFetch, signal) {
  if (Date.now() < cached.expires) return cached.token;
  const res = await doFetch(sa.token_uri || 'https://oauth2.googleapis.com/token', {
    method: 'POST',
    signal,
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: serviceAccountJwt(sa) }).toString(),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok || !data.access_token) throw new Error(`Google sign-in HTTP ${res.status}: ${data.error_description || data.error || 'no token'}`);
  cached = { token: data.access_token, expires: Date.now() + ((data.expires_in || 3600) - 120) * 1000 };
  return cached.token;
}

let authClientPromise = null;
async function bearerToken(v, doFetch, signal) {
  if (v.serviceAccount) return serviceAccountToken(v.serviceAccount, doFetch, signal);
  if (!authClientPromise) {
    authClientPromise = import('google-auth-library').then(({ GoogleAuth }) =>
      new GoogleAuth({ scopes: ['https://www.googleapis.com/auth/cloud-platform'] }).getClient(),
    );
  }
  const client = await authClientPromise;
  const { token } = await client.getAccessToken();
  if (!token) throw new Error('could not get a Google access token');
  return token;
}

/**
 * @param {string} system
 * @param {string} user
 * @param {{signal?: AbortSignal, fetchImpl?: typeof fetch}} [opts]
 * @returns {Promise<string>} the model's text (JSON)
 */
export async function judgeWithVertex(system, user, opts = {}) {
  return callVertex(vertexBody(system, user), opts);
}

/** Send one generateContent request and return the model's text. */
export async function callVertex(body, opts = {}) {
  const v = config.vertex;
  const doFetch = opts.fetchImpl || fetch;
  const signal = opts.signal || AbortSignal.timeout(15000);
  const headers = { 'content-type': 'application/json' };
  if (v.apiKey) headers['x-goog-api-key'] = v.apiKey;
  else if (v.project) headers.authorization = `Bearer ${await bearerToken(v, doFetch, signal)}`;
  else throw new Error('Vertex not configured: set VERTEX_API_KEY, VERTEX_SERVICE_ACCOUNT_JSON, or VERTEX_PROJECT + GOOGLE_APPLICATION_CREDENTIALS');

  const res = await doFetch(vertexEndpoint(v), { method: 'POST', signal, headers, body: JSON.stringify(body) });
  if (!res.ok) {
    const detail = await res.text().catch(() => '');
    throw new Error(`Vertex HTTP ${res.status}: ${detail.slice(0, 200)}`);
  }
  return vertexText(await res.json());
}
