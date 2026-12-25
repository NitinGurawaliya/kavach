import 'dotenv/config';

function parseContacts(raw) {
  if (!raw) return [];
  return raw
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
    .map((entry) => {
      const idx = entry.lastIndexOf(':');
      if (idx === -1) return { name: 'Family', phone: entry };
      return { name: entry.slice(0, idx).trim(), phone: entry.slice(idx + 1).trim() };
    });
}

/** The whole service-account JSON pasted into one setting (for hosts without a disk). */
function parseServiceAccount(raw) {
  if (!raw?.trim()) return null;
  try {
    const sa = JSON.parse(raw.replace(/^\uFEFF/, ''));
    if (sa.client_email && sa.private_key) return sa;
  } catch {
    /* reported below; never log the value */
  }
  console.error('VERTEX_SERVICE_ACCOUNT_JSON is not a service-account JSON file, so it is ignored.');
  return null;
}
const serviceAccount = parseServiceAccount(process.env.VERTEX_SERVICE_ACCOUNT_JSON);

export const config = {
  port: Number(process.env.PORT || 3000),
  publicUrl: (process.env.PUBLIC_URL || '').replace(/\/$/, ''),

  // Unlocks real calls on the main dashboard (/#key=...). Empty = nobody can see them there.
  adminKey: process.env.ADMIN_KEY || '',

  // Sign-up sends a WhatsApp message, so it is limited.
  signup: {
    perIpHour: Number(process.env.SIGNUP_PER_IP_HOUR || 10),
    perNumberDay: Number(process.env.SIGNUP_PER_NUMBER_DAY || 3),
    totalPerHour: Number(process.env.SIGNUP_TOTAL_PER_HOUR || 60),
  },

  // Kavach calls the parent's phone to join a protected call. Twilio charges per minute, so it is limited.
  join: {
    maxSeconds: Number(process.env.JOIN_MAX_SECONDS || 180),
    perNumberDay: Number(process.env.JOIN_PER_NUMBER_DAY || 20),
    totalPerDay: Number(process.env.JOIN_TOTAL_PER_DAY || 50),
    prefixes: (process.env.JOIN_PREFIXES || '+91').split(',').map((s) => s.trim()).filter(Boolean),
  },

  twilio: {
    accountSid: process.env.TWILIO_ACCOUNT_SID || '',
    authToken: process.env.TWILIO_AUTH_TOKEN || '',
    from: process.env.TWILIO_FROM || '',
    apiUrl: process.env.TWILIO_API_URL || 'https://api.twilio.com', // changed in tests only
    channel: (process.env.ALERT_CHANNEL || 'whatsapp').toLowerCase(),
    smsFrom: process.env.TWILIO_SMS_FROM || '',
  },

  sttProvider: (process.env.STT_PROVIDER || 'sarvam').toLowerCase(),
  llmProvider: (process.env.LLM_PROVIDER || 'vertex').toLowerCase(),

  sarvam: {
    apiKey: process.env.SARVAM_API_KEY || '',
    url: process.env.SARVAM_URL || 'wss://api.sarvam.ai/speech-to-text-realtime/ws',
    model: process.env.SARVAM_MODEL || 'saaras:v4',
    language: process.env.SARVAM_LANGUAGE || 'hi-IN',
    mode: process.env.SARVAM_MODE || 'codemix',
    encoding: (process.env.SARVAM_ENCODING || 'linear16').toLowerCase(),
    streamType: process.env.SARVAM_STREAM_TYPE || 'balanced',
  },

  vertex: {
    apiKey: process.env.VERTEX_API_KEY || '',
    serviceAccount,
    project: process.env.VERTEX_PROJECT || serviceAccount?.project_id || '',
    url: process.env.VERTEX_URL || '', // tests only: replaces https://...googleapis.com
    location: process.env.VERTEX_LOCATION || 'asia-south1',
    model: process.env.VERTEX_MODEL || 'gemini-3.8-flash',
    thinkingLevel: process.env.VERTEX_THINKING_LEVEL || 'LOW',
    credentialsFile: process.env.GOOGLE_APPLICATION_CREDENTIALS || '',
  },

  dataDir: process.env.DATA_DIR || 'data',
  kavachLineNumber: process.env.KAVACH_LINE_NUMBER || '',
  pairWindowMs: Number(process.env.PAIR_WINDOW_MS || 30000),

  deepgram: {
    apiKey: process.env.DEEPGRAM_API_KEY || '',
    model: process.env.DG_MODEL || 'nova-3',
    language: process.env.DG_LANGUAGE || 'multi',
  },

  llm: {
    apiKey: process.env.ANTHROPIC_API_KEY || '',
    model: process.env.LLM_MODEL || 'claude-haiku-5-5',
  },

  family: {
    parentName: process.env.PARENT_NAME || 'Parent',
    parentPhone: process.env.PARENT_PHONE || '',
    contacts: parseContacts(process.env.FAMILY_CONTACTS),
    alertLanguage: (process.env.ALERT_LANGUAGE || 'hi').toLowerCase(),
  },

  thresholds: {
    caution: Number(process.env.CAUTION_AT || 40),
    scam: Number(process.env.SCAM_AT || 70),
  },
};

const vertexReady = () => Boolean(config.vertex.apiKey || (config.vertex.project && (config.vertex.serviceAccount || config.vertex.credentialsFile)));

export const features = {
  get stt() {
    if (config.sttProvider === 'gemini') return vertexReady();
    return config.sttProvider === 'deepgram' ? Boolean(config.deepgram.apiKey) : Boolean(config.sarvam.apiKey);
  },
  get llm() {
    if (config.llmProvider === 'anthropic') return Boolean(config.llm.apiKey);
    return vertexReady();
  },
  get alerts() {
    return Boolean(config.twilio.accountSid && config.twilio.authToken && config.twilio.from);
  },
};
