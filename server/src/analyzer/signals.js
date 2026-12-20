// On-device signals from the Kavach app (they work even when the call merge fails).
// Scoring from PLAN.md §5.4.

export const SIGNAL_RULES = {
  remote_app_foreground: { label: 'A screen-sharing / remote-control app is open during the call', floor: 80, critical: true },
  remote_app_installed_during_call: { label: 'A remote-control app was installed during the call', add: 40, critical: true },
  banking_app_foreground: { label: 'A banking / UPI app is open while on a call with an unknown number', add: 20 },
  long_call_20: { label: 'Call with an unknown number is longer than 20 minutes', add: 15 },
  long_call_45: { label: 'Call with an unknown number is longer than 45 minutes (digital-arrest calls run for hours)', add: 25 },
};

/**
 * @param {object} s latest signals from the app
 * @param {number} [s.call_duration_min]
 * @param {boolean} [s.banking_app_foreground]
 * @param {boolean} [s.remote_app_foreground]
 * @param {boolean} [s.remote_app_installed_during_call]
 * @param {string} [s.foreground_app] app label, for the explanation
 * @returns {{add:number, floor:number, hits:Array<{id:string,label:string,why:string,critical:boolean}>}}
 */
export function scoreSignals(s = {}) {
  const hits = [];
  let add = 0;
  let floor = 0;
  const app = s.foreground_app ? ` (${s.foreground_app})` : '';
  const hit = (id, why = '') => {
    const r = SIGNAL_RULES[id];
    hits.push({ id, label: r.label, why: why || r.label, critical: Boolean(r.critical) });
    if (r.add) add += r.add;
    if (r.floor) floor = Math.max(floor, r.floor);
  };
  if (s.remote_app_foreground) hit('remote_app_foreground', `Remote app open${app}`);
  if (s.remote_app_installed_during_call) hit('remote_app_installed_during_call', `Remote app installed during call${s.installed_app ? ` (${s.installed_app})` : ''}`);
  if (s.banking_app_foreground) hit('banking_app_foreground', `Banking app open${app}`);
  const min = Number(s.call_duration_min) || 0;
  if (min > 45) hit('long_call_45', `Call is ${Math.round(min)} minutes long`);
  else if (min > 20) hit('long_call_20', `Call is ${Math.round(min)} minutes long`);
  return { add, floor, hits };
}
