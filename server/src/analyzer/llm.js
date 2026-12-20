// AI judge: reads the live transcript and explains whether it is a scam.
// Provider: Gemini on Vertex AI (default, see vertex.js) or Anthropic (LLM_PROVIDER=anthropic),
// both over plain fetch with the same prompt, JSON schema and safety parsing.
import { config } from '../config.js';
import { judgeWithVertex } from './vertex.js';

const SYSTEM = `You protect elderly parents in India from phone scams.
You get the live, partial transcript of a phone call from an unknown number.
It may be in Hindi (Devanagari or romanised), English or a mix, with speech-to-text errors.

Facts to apply:
- Real banks, police, CBI, customs, RBI, TRAI and courier companies NEVER ask for an OTP, PIN, CVV, card number, net-banking password, remote-access apps (AnyDesk, TeamViewer, QuickSupport) or screen sharing, and never ask to move money to a "safe" or "verification" account.
- "Digital arrest" does not exist in Indian law. Police do not arrest or interrogate over video call.
- Pressure to keep the call secret, not hang up, or act within minutes is a strong scam sign.
- Many calls are genuine: relatives, doctors, deliveries with no payment, bank reminders that ask for nothing. Do not over-flag. If there is no clear red flag, risk must be below 30.

Reply with ONE JSON object and nothing else:
{
  "risk": <integer 0-100>,
  "verdict": "safe" | "caution" | "scam",
  "scam_type": "Digital arrest" | "Bank OTP / card fraud" | "KYC / account block" | "Remote access / screen-share" | "Courier / parcel" | "Fake family emergency" | "Lottery / prize" | "Investment / job" | "Payment request" | "Other" | null,
  "red_flags": [ { "quote": "<exact words from the transcript, max 15 words>", "why": "<max 12 words>" } ],
  "parent_message_hi": "<calm instruction to the parent in simple Hindi, max 25 words>",
  "parent_message_en": "<same in simple English, max 25 words>",
  "family_summary": "<what is happening, for the son/daughter, English, max 30 words>"
}
At most 4 red_flags, quoted exactly from the transcript. For a safe call, red_flags is [] and the messages are reassuring.`;

function extractJson(text) {
  const start = text.indexOf('{');
  const end = text.lastIndexOf('}');
  if (start === -1 || end === -1) throw new Error('no JSON in model reply');
  return JSON.parse(text.slice(start, end + 1));
}

function clampResult(r) {
  const risk = Math.max(0, Math.min(100, Math.round(Number(r.risk) || 0)));
  const verdict = ['safe', 'caution', 'scam'].includes(r.verdict) ? r.verdict : risk >= 70 ? 'scam' : risk >= 40 ? 'caution' : 'safe';
  return {
    risk,
    verdict,
    scamType: r.scam_type || null,
    redFlags: Array.isArray(r.red_flags) ? r.red_flags.slice(0, 4).map((f) => ({ quote: String(f.quote || ''), why: String(f.why || '') })) : [],
    parentMessageHi: String(r.parent_message_hi || ''),
    parentMessageEn: String(r.parent_message_en || ''),
    familySummary: String(r.family_summary || ''),
  };
}

/**
 * Ask the AI judge about the transcript so far.
 * @param {string} transcript
 * @param {{signal?: AbortSignal}} [opts]
 */
export async function judgeTranscript(transcript, opts = {}) {
  const trimmedText = transcript.length > 3000 ? '…' + transcript.slice(-3000) : transcript;
  if (config.llmProvider !== 'anthropic') {
    const text = await judgeWithVertex(SYSTEM, userPrompt(trimmedText), opts);
    return clampResult(extractJson(text));
  }
  return judgeWithAnthropic(transcript, opts);
}

function userPrompt(trimmed) {
  return `Live call transcript so far:\n"""\n${trimmed}\n"""`;
}

async function judgeWithAnthropic(transcript, opts = {}) {
  if (!config.llm.apiKey) throw new Error('ANTHROPIC_API_KEY not set');
  const trimmed = transcript.length > 3000 ? '…' + transcript.slice(-3000) : transcript;

  const res = await fetch('https://api.anthropic.com/v1/messages', {
    method: 'POST',
    signal: opts.signal,
    headers: {
      'content-type': 'application/json',
      'x-api-key': config.llm.apiKey,
      'anthropic-version': '2023-06-01',
    },
    body: JSON.stringify({
      model: config.llm.model,
      max_tokens: 600,
      system: SYSTEM,
      messages: [{ role: 'user', content: userPrompt(trimmed) }],
    }),
  });

  if (!res.ok) {
    const body = await res.text().catch(() => '');
    throw new Error(`AI judge HTTP ${res.status}: ${body.slice(0, 200)}`);
  }
  const data = await res.json();
  const text = (data.content || []).map((c) => c.text || '').join('');
  return clampResult(extractJson(text));
}

export const _internal = { extractJson, clampResult, SYSTEM };
