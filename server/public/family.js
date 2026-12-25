// Family dashboard: one family's protected calls, signals, red flags, cuts and the phone's debug log.
const $ = (id) => document.getElementById(id);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
const familyId = location.pathname.split('/').pop();
const key = new URLSearchParams(location.search).get('k') || '';
const fmtT = (ms) => `${Math.floor(ms / 60000)}:${String(Math.floor((ms % 60000) / 1000)).padStart(2, '0')}`;

function callHtml(c) {
  const flags = c.redFlags.map((f) => `<li><b>“${esc(f.quote)}”</b> — ${esc(f.why)}</li>`).join('');
  const lines = c.lines.map((l) => `<div>${esc(l.text)}</div>`).join('');
  const events = (c.events || []).map((e) => `<div class="ev">${fmtT(e.t)} [${esc(e.kind)}] ${esc(e.text)}</div>`).join('');
  const alerts = c.alerts.map((a) => `<div class="ev">→ ${esc(a.to)} (${esc(a.kind || '')}, ${a.dryRun ? 'preview' : a.ok ? 'sent' : 'failed: ' + esc(a.error)}): ${esc(a.body)}</div>`).join('');
  return `<div class="call">
    <h3>${c.endedAt ? '' : '● '}${esc(c.label)} <span class="pill ${c.level}">${c.level} ${c.risk}%</span>
      <span class="muted">${new Date(c.startedAt).toLocaleString()} · ${c.mode === 'audio' ? 'listening on the Kavach line' : 'signals only (no audio)'}${c.test ? ' · test' : ''}</span></h3>
    ${c.cut ? `<div class="cutbox">🛑 <b>Kavach cut this call</b> at ${fmtT(c.cut.at)}: ${esc(c.cut.reason)}<br><span class="muted">${(c.cut.evidence || []).map(esc).join(' · ')}</span></div>` : ''}
    ${c.scamType ? `<div><b>Looks like:</b> ${esc(c.scamType)}</div>` : ''}
    ${flags ? `<div><b>Why:</b><ul>${flags}</ul></div>` : ''}
    <details><summary>Transcript (${c.lines.length} lines)</summary>${lines || '<p class="muted">No audio transcript.</p>'}</details>
    <details><summary>Timeline</summary>${events || '<p class="muted">—</p>'}</details>
    <details><summary>Messages sent (${c.alerts.length})</summary>${alerts || '<p class="muted">—</p>'}</details>
  </div>`;
}

let live = false;

async function refresh() {
  const res = await fetch(`/api/f/${encodeURIComponent(familyId)}?k=${encodeURIComponent(key)}`);
  if (!res.ok) {
    $('sub').textContent = 'This link is not valid. Use the dashboard link from your WhatsApp welcome message.';
    return;
  }
  const d = await res.json();
  live = d.appConnected || d.calls.some((c) => !c.endedAt);
  $('title').textContent = `Kavach — protecting ${d.family.parentName}`;
  $('sub').textContent = `Set up by ${d.family.childName}. Parent phone ${d.family.parentPhone}. Consent given ${d.family.consentAt ? new Date(d.family.consentAt).toLocaleString() : '—'}.`;
  $('chips').innerHTML = `<span class="chip ${d.appConnected ? 'on' : 'off'}">Phone ${d.appConnected ? 'connected (call in progress)' : 'idle'}</span>`;
  $('calls').innerHTML = d.calls.length ? d.calls.map(callHtml).join('') : '<p class="muted">No protected calls yet.</p>';
  const log = $('log');
  const atBottom = log.scrollTop + log.clientHeight >= log.scrollHeight - 20;
  log.textContent = d.debug.length ? d.debug.map((e) => `${new Date(e.at).toLocaleTimeString()}  ${e.msg}`).join('\n') : '(empty)';
  if (atBottom) log.scrollTop = log.scrollHeight;
}

// Every 2 s during a call, every 10 s otherwise, and not at all in a hidden tab: a page left open
// all day would otherwise use up much of the free hosting plan's daily requests.
async function loop() {
  if (!document.hidden) await refresh().catch(() => {});
  setTimeout(loop, live ? 2000 : 10000);
}
document.addEventListener('visibilitychange', () => {
  if (!document.hidden) refresh().catch(() => {});
});
loop();
