// Live link to the Kavach app during a protected call: wss://SERVER/app?token=deviceToken
// Server -> app messages: {type:'risk', level, risk, reasonHi, reasonEn} and {type:'cut', reasonHi, reasonEn}.
const sockets = new Map(); // familyId -> Set<WebSocket>

/** Start empty (Cloudflare can reuse loaded code for a fresh Durable Object). */
export function resetDevices() {
  sockets.clear();
}

export function addAppSocket(familyId, ws) {
  if (!sockets.has(familyId)) sockets.set(familyId, new Set());
  sockets.get(familyId).add(ws);
  ws.send(JSON.stringify({ type: 'hello', familyId }));
  ws.on('message', (raw) => {
    // The app may send {"type":"ping"}; answer so it can tell the link is alive.
    try {
      if (JSON.parse(raw.toString()).type === 'ping') ws.send(JSON.stringify({ type: 'pong' }));
    } catch {
      /* ignore */
    }
  });
  ws.on('close', () => sockets.get(familyId)?.delete(ws));
}

/** @returns {number} how many app sockets got the message */
export function sendToApp(familyId, msg) {
  let n = 0;
  for (const ws of sockets.get(familyId) || []) {
    if (ws.readyState === 1) {
      ws.send(JSON.stringify(msg));
      n++;
    }
  }
  return n;
}

export function appConnected(familyId) {
  return [...(sockets.get(familyId) || [])].some((ws) => ws.readyState === 1);
}
