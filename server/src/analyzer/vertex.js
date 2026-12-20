// Gemini on Vertex AI, over REST generateContent.
// Docs: https://cloud.google.com/vertex-ai/generative-ai/docs/start/express-mode/overview
//       https://cloud.google.com/vertex-ai/generative-ai/docs/multimodal/control-generated-output
//       https://cloud.google.com/vertex-ai/generative-ai/docs/thinking
// Auth: VERTEX_API_KEY (express mode, global endpoint, x-goog-api-key header) or a
// service account (GOOGLE_APPLICATION_CREDENTIALS + VERTEX_PROJECT) via google-auth-library.
import { config } from '../config.js';

export function vertexEndpoint(v = config.vertex) {
  const model = encodeURIComponent(v.model);
  if (v.apiKey) {
    return `https://aiplatform.googleapis.com/v1/publishers/google/models/${model}:generateContent`;
  }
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

let authClientPromise = null;
async function bearerToken() {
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
  const v = config.vertex;
  const doFetch = opts.fetchImpl || fetch;
  const headers = { 'content-type': 'application/json' };
  if (v.apiKey) headers['x-goog-api-key'] = v.apiKey;
  else if (v.project) headers.authorization = `Bearer ${await bearerToken()}`;
  else throw new Error('Vertex not configured: set VERTEX_API_KEY, or VERTEX_PROJECT + GOOGLE_APPLICATION_CREDENTIALS');

  const signal = opts.signal || AbortSignal.timeout(15000);
  const res = await doFetch(vertexEndpoint(v), { method: 'POST', signal, headers, body: JSON.stringify(vertexBody(system, user, v)) });
  if (!res.ok) {
    const body = await res.text().catch(() => '');
    throw new Error(`Vertex HTTP ${res.status}: ${body.slice(0, 200)}`);
  }
  return vertexText(await res.json());
}
