// Sends the warning to the parent and to the family over WhatsApp or SMS (Twilio).
import { config, features } from './config.js';

function firstFamilyName() {
  return config.family.contacts[0]?.name || 'family';
}

export function parentMessage(snap) {
  const type = snap.scamType ? ` (${snap.scamType})` : '';
  const child = firstFamilyName();
  if (config.family.alertLanguage === 'en') {
    return snap.parentMessageEn
      ? `⚠️ ${snap.parentMessageEn}`
      : `⚠️ Careful: this call looks like a scam${type}. Don't share any OTP, PIN or money. Hang up now and call ${child}.`;
  }
  return snap.parentMessageHi
    ? `⚠️ ${snap.parentMessageHi}`
    : `⚠️ सावधान: यह कॉल धोखा लग रहा है${type}। OTP, PIN या पैसे किसी को मत दीजिए। अभी फ़ोन काट दीजिए और ${child} को कॉल कीजिए।`;
}

export function familyMessage(snap) {
  const parent = config.family.parentName;
  const flags = snap.redFlags
    .slice(0, 3)
    .map((f) => `• "${f.quote}" (${f.why})`)
    .join('\n');
  const summary = snap.familySummary ? `\n${snap.familySummary}\n` : '\n';
  return (
    `🚨 Kavach: ${parent} is on a call that looks like a scam` +
    `${snap.scamType ? ` (${snap.scamType})` : ''}, risk ${snap.risk}%.` +
    `${summary}${flags ? `Red flags:\n${flags}\n` : ''}` +
    `Call ${parent} now and tell them to hang up.`
  ).slice(0, 1500);
}

function toAddress(phone) {
  if (config.twilio.channel === 'whatsapp' && !phone.startsWith('whatsapp:')) return `whatsapp:${phone}`;
  return phone;
}

async function sendMessage(to, body) {
  const { accountSid, authToken, from } = config.twilio;
  const url = `https://api.twilio.com/2010-04-01/Accounts/${accountSid}/Messages.json`;
  const res = await fetch(url, {
    method: 'POST',
    headers: {
      authorization: 'Basic ' + Buffer.from(`${accountSid}:${authToken}`).toString('base64'),
      'content-type': 'application/x-www-form-urlencoded',
    },
    body: new URLSearchParams({ From: from, To: toAddress(to), Body: body }),
  });
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    throw new Error(`Twilio ${res.status}: ${text.slice(0, 200)}`);
  }
  return res.json();
}

/**
 * Warn the parent and every family contact. Each recipient is tried separately,
 * so one wrong number does not stop the others.
 * @returns {Promise<Array<{to:string, who:string, ok:boolean, error?:string, dryRun?:boolean}>>}
 */
export async function sendScamAlerts(snap, { dryRun = false } = {}) {
  const jobs = [];
  if (config.family.parentPhone) {
    jobs.push({ who: config.family.parentName, to: config.family.parentPhone, body: parentMessage(snap) });
  }
  for (const c of config.family.contacts) {
    jobs.push({ who: c.name, to: c.phone, body: familyMessage(snap) });
  }

  if (!jobs.length) {
    // Nobody set up yet: still show what the family would receive.
    jobs.push({ who: 'Family (set FAMILY_CONTACTS)', to: '', body: familyMessage(snap) });
  }

  if (dryRun || !features.alerts) {
    // Demo mode or no Twilio keys: show what would have been sent instead of sending.
    return jobs.map((j) => ({ who: j.who, to: j.to, ok: true, dryRun: true, body: j.body }));
  }

  return Promise.all(
    jobs.map(async (j) => {
      if (!j.to) return { who: j.who, to: j.to, ok: false, error: 'no phone number set', body: j.body };
      try {
        await sendMessage(j.to, j.body);
        return { who: j.who, to: j.to, ok: true, body: j.body };
      } catch (err) {
        return { who: j.who, to: j.to, ok: false, error: err.message, body: j.body };
      }
    }),
  );
}
