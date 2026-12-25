// Sends warnings to the parent and the family over WhatsApp and/or SMS (Twilio).
// Docs: https://www.twilio.com/docs/whatsapp/api , https://www.twilio.com/docs/whatsapp/sandbox
// WhatsApp free-form text reaches a user only within 24 h of that user messaging us, and the
// sandbox sends at most one message every 3 s. See DECISIONS.md.
import { config, features } from './config.js';

/**
 * Who gets told, and in which language. For app-registered families this comes from the
 * family record; otherwise from .env (the original single-family setup).
 * @typedef {{parentName:string, parentPhone:string, childName:string, contacts:Array<{name:string, phone:string}>, language:'hi'|'en'}} AlertContext
 */

/** @returns {AlertContext} */
export function envContext() {
  return {
    parentName: config.family.parentName,
    parentPhone: config.family.parentPhone,
    childName: config.family.contacts[0]?.name || 'family',
    contacts: config.family.contacts,
    language: config.family.alertLanguage === 'en' ? 'en' : 'hi',
  };
}

/** @returns {AlertContext} */
export function familyContext(f) {
  return {
    parentName: f.parentName,
    parentPhone: f.parentPhone,
    childName: f.childName,
    contacts: f.childWhatsapp ? [{ name: f.childName, phone: f.childWhatsapp }] : [],
    language: f.language === 'en' ? 'en' : 'hi',
  };
}

export function parentMessage(snap, ctx = envContext()) {
  const type = snap.scamType ? ` (${snap.scamType})` : '';
  const child = ctx.childName;
  if (ctx.language === 'en') {
    return snap.parentMessageEn
      ? `⚠️ ${snap.parentMessageEn}`
      : `⚠️ Careful: this call looks like a scam${type}. Don't share any OTP, PIN or money. Hang up now and call ${child}.`;
  }
  return snap.parentMessageHi
    ? `⚠️ ${snap.parentMessageHi}`
    : `⚠️ सावधान: यह कॉल धोखा लग रहा है${type}। OTP, PIN या पैसे किसी को मत दीजिए। अभी फ़ोन काट दीजिए और ${child} को कॉल कीजिए।`;
}

function flagLines(snap, n = 3) {
  return snap.redFlags
    .slice(0, n)
    .map((f) => `• "${f.quote}" (${f.why})`)
    .join('\n');
}

export function familyMessage(snap, ctx = envContext()) {
  const parent = ctx.parentName;
  const flags = flagLines(snap);
  const summary = snap.familySummary ? `\n${snap.familySummary}\n` : '\n';
  return (
    `🚨 Kavach: ${parent} is on a call that looks like a scam` +
    `${snap.scamType ? ` (${snap.scamType})` : ''}, risk ${snap.risk}%.` +
    `${summary}${flags ? `Red flags:\n${flags}\n` : ''}` +
    `Call ${parent} now and tell them to hang up.`
  ).slice(0, 1500);
}

export function cautionMessage(snap, ctx = envContext()) {
  const flags = flagLines(snap, 2);
  const who = snap.otherNumber ? ` (${snap.otherNumber})` : '';
  return (
    `⚠️ Kavach heads-up: ${ctx.parentName} is on a call with an unknown number${who} that shows warning signs, risk ${snap.risk}%.` +
    `${flags ? `\n${flags}` : ''}\nKavach is listening and will alert you if it gets worse.`
  ).slice(0, 1500);
}

export function cutMessage(snap, ctx, reason) {
  return (
    `🛑 Kavach cut ${ctx.parentName}'s call: ${reason}.` +
    `${snap.scamType ? ` Looks like: ${snap.scamType}.` : ''} Call them now.`
  ).slice(0, 1500);
}

export function welcomeMessage(ctx, link) {
  return `🛡️ Kavach is now protecting ${ctx.parentName}. You'll get alerts here. Dashboard: ${link}\nTip: send any message here once a day so WhatsApp keeps delivering alerts.`;
}

function toAddress(phone, channel) {
  if (channel === 'whatsapp' && !phone.startsWith('whatsapp:')) return `whatsapp:${phone}`;
  return phone.replace(/^whatsapp:/, '');
}

const SANDBOX = 'whatsapp:+14155238886';
let nextSandboxSlot = 0;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function twilioSend(to, body, channel) {
  const { accountSid, authToken } = config.twilio;
  let from = config.twilio.from;
  if (channel === 'sms') from = config.twilio.smsFrom || from.replace(/^whatsapp:/, '');
  if (channel === 'whatsapp' && !from.startsWith('whatsapp:')) from = `whatsapp:${from}`;
  if (channel === 'whatsapp' && from === SANDBOX) {
    // Sandbox limit: one message every 3 seconds.
    const wait = nextSandboxSlot - Date.now();
    nextSandboxSlot = Math.max(Date.now(), nextSandboxSlot) + 3100;
    if (wait > 0) await sleep(wait);
  }
  const url = `${config.twilio.apiUrl}/2010-04-01/Accounts/${accountSid}/Messages.json`;
  const res = await fetch(url, {
    method: 'POST',
    headers: {
      authorization: 'Basic ' + Buffer.from(`${accountSid}:${authToken}`).toString('base64'),
      'content-type': 'application/x-www-form-urlencoded',
    },
    body: new URLSearchParams({ From: from, To: toAddress(to, channel), Body: body }),
  });
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    throw new Error(`Twilio ${res.status}: ${text.slice(0, 200)}`);
  }
  return res.json();
}

function channels() {
  const c = config.twilio.channel;
  if (c === 'both') return ['whatsapp', 'sms'];
  return [c === 'sms' ? 'sms' : 'whatsapp'];
}

/**
 * Send a list of messages; each recipient is tried separately so one wrong number
 * does not stop the others. Without Twilio keys (or with dryRun) nothing is sent and
 * the messages are returned as a preview.
 * @param {Array<{who:string,to:string,body:string,kind?:string}>} jobs
 */
export async function sendMessages(jobs, { dryRun = false } = {}) {
  if (dryRun || !features.alerts) {
    return jobs.map((j) => ({ ...j, ok: true, dryRun: true }));
  }
  const out = [];
  for (const j of jobs) {
    if (!j.to) {
      out.push({ ...j, ok: false, error: 'no phone number set' });
      continue;
    }
    const errors = [];
    let ok = false;
    for (const ch of channels()) {
      try {
        await twilioSend(j.to, j.body, ch);
        ok = true;
      } catch (err) {
        errors.push(`${ch}: ${err.message}`);
      }
    }
    out.push({ ...j, ok, error: errors.join('; ') || undefined });
  }
  return out;
}

/**
 * Scam alert to the parent and every family contact.
 * @returns {Promise<Array<{to:string, who:string, ok:boolean, error?:string, dryRun?:boolean}>>}
 */
export async function sendScamAlerts(snap, { dryRun = false, ctx = envContext() } = {}) {
  const jobs = [];
  if (ctx.parentPhone) jobs.push({ who: ctx.parentName, to: ctx.parentPhone, body: parentMessage(snap, ctx), kind: 'scam' });
  for (const c of ctx.contacts) jobs.push({ who: c.name, to: c.phone, body: familyMessage(snap, ctx), kind: 'scam' });
  if (!jobs.length) {
    // Nobody set up yet: still show what the family would receive.
    jobs.push({ who: 'Family (set FAMILY_CONTACTS)', to: '', body: familyMessage(snap, ctx), kind: 'scam' });
    return jobs.map((j) => ({ ...j, ok: true, dryRun: true }));
  }
  return sendMessages(jobs, { dryRun });
}

/** Messages to the family contacts only (caution heads-up, cut notice, welcome). */
export async function sendToFamily(ctx, body, kind, { dryRun = false } = {}) {
  const jobs = ctx.contacts.map((c) => ({ who: c.name, to: c.phone, body, kind }));
  if (!jobs.length) return [{ who: 'Family (not set)', to: '', body, kind, ok: true, dryRun: true }];
  return sendMessages(jobs, { dryRun });
}
