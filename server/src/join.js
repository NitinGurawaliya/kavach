// Kavach calls the parent's phone during a protected call; the app answers and merges it. The
// parent needs no ISD or balance. Docs: https://www.twilio.com/docs/voice/api/call-resource
import { config } from './config.js';

async function twilio(path, params) {
  const { accountSid, authToken, apiUrl } = config.twilio;
  const res = await fetch(`${apiUrl}/2010-04-01/Accounts/${accountSid}/${path}`, {
    method: 'POST',
    headers: {
      authorization: 'Basic ' + Buffer.from(`${accountSid}:${authToken}`).toString('base64'),
      'content-type': 'application/x-www-form-urlencoded',
    },
    body: new URLSearchParams(params),
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(`Twilio ${res.status} ${body.code || ''}: ${String(body.message || '').slice(0, 200)}`);
  return body;
}

export function joinConfigured() {
  return Boolean(config.twilio.accountSid && config.twilio.authToken && config.kavachLineNumber);
}

/** Only ordinary numbers in allowed countries: foreign and premium numbers can be very expensive. */
export function joinAllowedTo(number) {
  return config.join.prefixes.some((p) => number.startsWith(p));
}

/** @returns {Promise<string>} the Twilio call SID. Twilio itself ends the call at the time limit. */
export async function callParent(to, webhookUrl, statusUrl) {
  const call = await twilio('Calls.json', [
    ['To', to],
    ['From', config.kavachLineNumber],
    ['Url', webhookUrl],
    ['Method', 'POST'],
    ['Timeout', '30'],
    ['TimeLimit', String(config.join.maxSeconds)],
    ['StatusCallback', statusUrl], // says whether the phone rang, and if not why
    ...['initiated', 'ringing', 'answered', 'completed'].map((e) => ['StatusCallbackEvent', e]),
  ]);
  return call.sid;
}

/** Ends a ringing or running call. Never throws: the time limit is the backstop. */
export async function hangUp(sid) {
  try {
    await twilio(`Calls/${sid}.json`, { Status: 'completed' });
  } catch (err) {
    console.error('could not end the Kavach call:', err.message);
  }
}
