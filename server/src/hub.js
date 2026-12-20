// Broadcasts call events to every open dashboard.
const clients = new Set();
const sessions = new Map(); // id -> latest snapshot, so a dashboard opened mid-call catches up

export function addDashboard(ws) {
  clients.add(ws);
  ws.send(JSON.stringify({ type: 'snapshot', sessions: [...sessions.values()] }));
  ws.on('close', () => clients.delete(ws));
}

export function publish(event) {
  if (event.session) sessions.set(event.session.id, event.session);
  const msg = JSON.stringify(event);
  for (const ws of clients) {
    if (ws.readyState === 1) ws.send(msg);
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
