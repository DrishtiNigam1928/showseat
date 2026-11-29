// Live seat updates over WebSocket (STOMP). The server publishes to /topic/events/{id}/seats
// whenever a seat is held, released, expires or is sold.

export function watchEvent(eventId, { onUpdate, onStatus, onResync }) {
  const cfg = window.SHOWSEAT || {};
  const url = cfg.wsUrl
    || (cfg.apiBase
      ? cfg.apiBase.replace(/^http/, 'ws').replace(/\/$/, '') + '/ws'
      : `${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/ws`);

  let connectedBefore = false;
  const client = new window.StompJs.Client({
    brokerURL: url,
    reconnectDelay: 2000,
    heartbeatIncoming: 0,
    heartbeatOutgoing: 0,
  });

  client.onConnect = () => {
    onStatus('live');
    client.subscribe(`/topic/events/${eventId}/seats`, (message) => {
      try { onUpdate(JSON.parse(message.body)); } catch { /* ignore a malformed message */ }
    });
    // Messages sent while we were disconnected are gone, so ask the REST API for the truth.
    if (connectedBefore) onResync();
    connectedBefore = true;
  };
  client.onWebSocketClose = () => onStatus('offline');
  client.onWebSocketError = () => onStatus('offline');

  onStatus('connecting');
  client.activate();
  return () => { client.deactivate(); };
}
