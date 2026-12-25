// When may Kavach cut a call? Only when near-certain, and never on one opinion alone:
//  - the AI judge says scam (85+) and two checks agree: its quotes are really in the transcript
//    (or the rules are certain by themselves), and the rules saw something too (or the AI said scam twice);
//  - or the AI is unavailable and the rules are certain: an OTP/PIN/remote-app request plus a scam story;
//  - or a remote-control app is open on the phone during the call.
// Mentioning an OTP is not enough: delivery agents and cab drivers ask for one too.
// Never on caution, never on test calls, never on saved contacts.
import { rulesAreCertain } from './rules.js';

export const AI_CUT_AT = 85;

/**
 * @param {object} snap CallSession snapshot
 * @returns {{cut:boolean, reason:string, evidence:string[]}}
 */
export function autoCutDecision(snap) {
  const no = (reason) => ({ cut: false, reason, evidence: [] });
  if (snap.test) return no('test call');
  if (snap.fromContact) return no('saved contact');
  if (snap.cut) return no('already cut');
  if (snap.endedAt) return no('call is over');
  if (snap.level !== 'scam') return no(`level is ${snap.level}`);

  const evidence = [];
  const hits = snap.ruleHits || [];
  const certain = rulesAreCertain(hits);
  const aiSaysScam = snap.aiRisk >= AI_CUT_AT && snap.aiVerdict === 'scam';
  const agreed = aiSaysScam && (snap.aiVerified || certain) && (hits.length > 0 || snap.aiScamChecks >= 2);
  if (agreed) {
    const flag = snap.aiVerified && snap.redFlags?.find((f) => !f.signal);
    if (flag) evidence.push(`${flag.why}: "${flag.quote}"`);
  }
  if (agreed || (!snap.aiDecides && certain)) {
    for (const h of hits) if (h.critical) evidence.push(`${h.label}: "${h.quote || h.match}"`);
  }
  if (agreed) evidence.push(`AI judge risk ${snap.aiRisk}%`);
  if (snap.signals?.remote_app_foreground) evidence.push(`Remote-control app open${snap.signals.foreground_app ? ` (${snap.signals.foreground_app})` : ''}`);
  if (!evidence.length) return no('scam level but nothing near-certain: warn only');
  return { cut: true, reason: evidence[0], evidence };
}
