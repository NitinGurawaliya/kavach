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

export const config = {
  port: Number(process.env.PORT || 3000),
  publicUrl: (process.env.PUBLIC_URL || '').replace(/\/$/, ''),

  twilio: {
    accountSid: process.env.TWILIO_ACCOUNT_SID || '',
    authToken: process.env.TWILIO_AUTH_TOKEN || '',
    from: process.env.TWILIO_FROM || '',
    channel: (process.env.ALERT_CHANNEL || 'whatsapp').toLowerCase(),
  },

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

export const features = {
  get stt() {
    return Boolean(config.deepgram.apiKey);
  },
  get llm() {
    return Boolean(config.llm.apiKey);
  },
  get alerts() {
    return Boolean(config.twilio.accountSid && config.twilio.authToken && config.twilio.from);
  },
};
