// Kavach dashboard: shows each call live, why it was flagged, and what the family received.
const calls = new Map();
const interim = new Map();
let selected = null;

// Open the dashboard as /#key=ADMIN_KEY to see real calls. The part after # never reaches the server logs.
const adminKey = new URLSearchParams(location.hash.slice(1)).get('key') || '';
let keyRejected = false;

const $ = (id) => document.getElementById(id);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

const LEVEL_TEXT = {
  safe: 'Looks safe',
  caution: 'Be careful',
  scam: 'Likely scam — hang up',
};

function highlight(text, hits) {
  let html = esc(text);
  const words = [...new Set(hits.flatMap((h) => h.matches || [h.match]).filter(Boolean))].sort((a, b) => b.length - a.length);
  for (const w of words) {
    const re = new RegExp(esc(w).replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'gi');
    html = html.replace(re, (m) => `<mark>${m}</mark>`);
  }
  return html;
}

function renderList() {
  const list = $('callList');
  const items = [...calls.values()].sort((a, b) => b.startedAt - a.startedAt);
  if (!items.length) {
    list.innerHTML = '<li class="empty">No calls yet.</li>';
    return;
  }
  list.innerHTML = items
    .map(
      (c) => `<li data-id="${c.id}" class="${c.id === selected ? 'active' : ''}">
        <span class="call-name">${c.endedAt ? '' : '● '}${esc(c.label)}</span>
        <span class="pill ${c.level}">${c.level}</span>
      </li>`,
    )
    .join('');
  for (const li of list.querySelectorAll('li[data-id]')) {
    li.onclick = () => {
      selected = li.dataset.id;
      render();
    };
  }
}

function renderDetail() {
  const c = calls.get(selected);
  if (!c) return;
  const advice =
    c.level === 'scam'
      ? c.parentMessageEn || 'Do not share any OTP, PIN or money. Hang up and call family on a number you know.'
      : c.level === 'caution'
        ? 'Some warning signs. Do not share codes or money while this is checked.'
        : 'No warning signs so far.';

  const lines = c.lines
    .map((l) => `<div class="line"><div class="who">${esc(l.speaker || 'Call')}</div>${highlight(l.text, c.ruleHits)}</div>`)
    .join('');
  const live = interim.get(c.id);
  const flags = c.redFlags.length
    ? c.redFlags.map((f) => `<li><div class="q">“${esc(f.quote)}”</div><div class="why">${esc(f.why)}</div></li>`).join('')
    : '<li class="muted" style="border:0;padding:0">None so far.</li>';

  const aiNote = c.aiError
    ? `AI judge unavailable (${esc(c.aiError)}); using red-flag rules.`
    : c.aiRisk == null
      ? 'Red-flag rules only (AI judge off).'
      : `AI judge: ${c.aiRisk}% (${esc(c.aiVerdict)}). Rules: ${c.ruleScore}%.`;

  const cutHtml = c.cut
    ? `<div class="status scam" style="margin-bottom:12px"><div><div class="big">🛑 Kavach cut this call</div><div class="type">${esc(c.cut.reason)}</div></div></div>`
    : '';
  const modeHtml = c.familyId
    ? `<div class="ai-note">${c.mode === 'audio' ? 'Kavach line merged: listening to the call.' : 'Signals only (merge not done / failed): no audio.'}${c.test ? ' Test call: no alerts.' : ''}</div>`
    : '';
  $('detail').innerHTML = `${cutHtml}
    <div class="status ${c.level}" role="status" aria-live="polite">
      <div>
        <div class="big">${LEVEL_TEXT[c.level]}</div>
        <div class="type">${c.scamType ? esc(c.scamType) : esc(c.label)}</div>
      </div>
      <div class="pct">${c.risk}%</div>
      <div class="meter"><div style="width:${c.risk}%"></div></div>
      <div class="advice">${esc(advice)}</div>
    </div>
    <div class="grid2">
      <div class="card">
        <h2>Live transcript</h2>
        <div class="transcript" id="transcript">${lines}${live && !c.endedAt ? `<div class="line interim">${esc(live)}…</div>` : ''}</div>
      </div>
      <div class="card">
        <h2>Why</h2>
        <ul class="flags">${flags}</ul>
        <div class="ai-note">${aiNote}</div>${modeHtml}
      </div>
    </div>`;
  const t = $('transcript');
  if (t) t.scrollTop = t.scrollHeight;
}

function renderPhone() {
  const c = calls.get(selected);
  const box = $('phoneMessages');
  if (!c || !c.alerts.length) {
    box.innerHTML = '<p class="muted">Warnings appear here when a call turns into a scam.</p>';
    return;
  }
  box.innerHTML = c.alerts
    .map((a) => {
      const status = a.dryRun ? 'preview, not sent' : a.ok ? 'sent' : `failed: ${a.error}`;
      return `<div class="bubble"><div class="to">To ${esc(a.to)} · ${esc(status)}</div>${esc(a.body || '')}</div>`;
    })
    .join('');
}

function render() {
  renderList();
  renderDetail();
  renderPhone();
}

function upsert(session) {
  calls.set(session.id, session);
  if (!selected) selected = session.id;
  render();
}

function connect() {
  const ws = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/live`);
  ws.onopen = () => {
    if (adminKey && !keyRejected) ws.send(JSON.stringify({ type: 'auth', key: adminKey }));
  };
  ws.onmessage = (e) => {
    const msg = JSON.parse(e.data);
    if (msg.type === 'snapshot') {
      for (const s of msg.sessions) calls.set(s.id, s);
      if (!selected && msg.sessions.length) {
        selected = [...msg.sessions].sort((a, b) => b.startedAt - a.startedAt)[0].id;
      }
      render();
    } else if (msg.session) {
      if (msg.type === 'update' && !calls.has(msg.session.id)) selected = msg.session.id; // follow a new call
      upsert(msg.session);
    } else if (msg.type === 'interim') {
      interim.set(msg.id, msg.text);
      if (msg.id === selected) renderDetail();
    } else if (msg.type === 'warning') {
      console.warn(msg.message);
    }
  };
  ws.onclose = (e) => {
    if (e.code === 1008) {
      keyRejected = true;
      $('access').textContent = 'That admin key is wrong. Showing demo calls only.';
    }
    setTimeout(connect, 1500);
  };
}

async function init() {
  const status = await (await fetch('/api/status')).json();
  $('chips').innerHTML = [
    ['Speech-to-text', status.speechToText],
    ['AI judge', status.aiJudge],
    [`Alerts: ${status.alerts}`, status.alerts !== 'dry-run'],
  ]
    .map(([label, on]) => `<span class="chip ${on ? 'on' : 'off'}">${esc(label)}</span>`)
    .join('');

  const samples = await (await fetch('/api/samples')).json();
  $('demoButtons').innerHTML = samples.map((s) => `<button data-id="${s.id}">▶ ${esc(s.title)}</button>`).join('');
  for (const b of $('demoButtons').querySelectorAll('button')) {
    b.onclick = async () => {
      const res = await fetch(`/api/demo/${b.dataset.id}${$('realAlerts').checked ? '?alerts=1' : ''}`, {
        method: 'POST',
        headers: adminKey ? { authorization: `Bearer ${adminKey}` } : {},
      });
      $('demoError').textContent = res.ok ? '' : (await res.json()).error;
    };
  }
  $('realAlertsRow').hidden = !adminKey;
  if (!adminKey) $('access').textContent = 'Showing demo calls only. Real calls need the admin key.';
  connect();
}

init();
