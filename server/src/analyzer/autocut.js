// When may Kavach cut a call? Only when near-certain (PLAN.md §5.4):
// level is scam AND (a critical rule hit — OTP, PIN/CVV/card, remote app —
// OR AI risk >= 85 OR a remote-control app is in the foreground).
// Never on caution, never on test calls, never on saved contacts.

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
  if (snap.level !== 'scam') return no(`level is ${snap.level}`);

  const evidence = [];
  for (const h of snap.ruleHits || []) {
    if (h.critical) evidence.push(`${h.label}: "${h.quote || h.match}"`);
  }
  if (snap.aiRisk != null && snap.aiRisk >= AI_CUT_AT) evidence.push(`AI judge risk ${snap.aiRisk}%`);
  if (snap.signals?.remote_app_foreground) evidence.push(`Remote-control app open${snap.signals.foreground_app ? ` (${snap.signals.foreground_app})` : ''}`);
  if (!evidence.length) return no('scam level but nothing near-certain: warn only');
  return { cut: true, reason: evidence[0], evidence };
}
