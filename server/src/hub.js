// Broadcasts call events to open dashboards. Real calls go only to dashboards that sent the
// admin key; everyone else sees demo calls. Families use their own /f/{id}?k= page.
import { isAdminKey } from './security.js';

const clients = new Map(); // ws -> {admin: boolean}
const sessions = new Map(); // id -> latest snapshot, so a dashboard opened mid-call catches up

/** Start empty (Cloudflare can reuse loaded code for a fresh Durable Object). */
export function resetHub() {
  clients.clear();
  sessions.clear();
}

const isDemo = (session) => session?.source === 'demo';

function sendSnapshot(ws, admin) {
  const visible = [...sessions.values()].filter((s) => admin || isDemo(s));
  ws.send(JSON.stringify({ type: 'snapshot', admin, sessions: visible }));
}

export function addDashboard(ws) {
  const client = { admin: false };
  clients.set(ws, client);
  sendSnapshot(ws, false);
  // The key comes in a message, not the URL, so it stays out of access logs.
  ws.on('message', (raw) => {
    let msg;
    try {
      msg = JSON.parse(raw.toString());
    } catch {
      return;
    }
    if (msg?.type !== 'auth') return;
    if (!isAdminKey(msg.key)) {
      ws.close(1008, 'bad admin key');
      return;
    }
    client.admin = true;
    sendSnapshot(ws, true);
  });
  ws.on('close', () => clients.delete(ws));
}

export function publish(event) {
  if (event.session) sessions.set(event.session.id, event.session);
  const msg = JSON.stringify(event);
  for (const [ws, { admin }] of clients) {
    // Events without a session (interim text, warnings) come from real calls.
    if (ws.readyState === 1 && (admin || isDemo(event.session))) ws.send(msg);
  }
}

export function forget(id) {
  // Keep finished calls on screen for review, but cap memory.
  if (sessions.size > 50) {
    const oldest = sessions.keys().next().value;
    sessions.delete(oldest);
  }
  return id;
}
