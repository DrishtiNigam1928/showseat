// Thin fetch wrapper: adds the JWT, turns failures into ApiError, and tracks two things the UI needs:
// the server's clock (so hold countdowns match the server even if this computer's clock is off)
// and the rate-limit headers (so the page can show how many requests are left).

const cfg = window.SHOWSEAT || {};
const BASE = (cfg.apiBase || '').replace(/\/$/, '');

const storage = {
  get(key) { try { return localStorage.getItem(key); } catch { return null; } },
  set(key, value) { try { localStorage.setItem(key, value); } catch { /* storage blocked: stay logged in for this tab only */ } },
  remove(key) { try { localStorage.removeItem(key); } catch { /* ignore */ } },
};

let token = storage.get('showseat.token');
let skewMs = 0; // server time minus this computer's time

export const auth = {
  get token() { return token; },
  set(value) {
    token = value;
    if (value) storage.set('showseat.token', value); else storage.remove('showseat.token');
  },
};

export const serverNow = () => Date.now() + skewMs;

export class ApiError extends Error {
  constructor(status, message, data, retryAfter) {
    super(message);
    this.status = status;
    this.data = data;
    this.retryAfter = retryAfter;
  }
}

const limitListeners = new Set();
export function onLimit(fn) {
  limitListeners.add(fn);
  return () => limitListeners.delete(fn);
}

async function request(method, path, body) {
  const headers = { Accept: 'application/json' };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (token) headers.Authorization = `Bearer ${token}`;

  let res;
  try {
    res = await fetch(BASE + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  } catch {
    throw new ApiError(0, 'Cannot reach the server. Check your connection and try again.');
  }

  const date = res.headers.get('Date');
  if (date) skewMs = new Date(date).getTime() - Date.now();

  const remaining = res.headers.get('X-RateLimit-Remaining');
  if (remaining !== null) {
    const info = { remaining: Number(remaining), limit: Number(res.headers.get('X-RateLimit-Limit')) };
    limitListeners.forEach((fn) => fn(info));
  }

  if (res.status === 204) return null;
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { /* non-JSON error page */ }

  if (!res.ok) {
    if (res.status === 401 && token && path !== '/api/auth/login' && path !== '/api/auth/logout') {
      auth.set(null);
      window.dispatchEvent(new Event('showseat:logout'));
    }
    throw new ApiError(res.status, (data && data.message) || res.statusText || 'Request failed', data,
      Number(res.headers.get('Retry-After')) || 0);
  }
  return data;
}

export const api = {
  get: (path) => request('GET', path),
  post: (path, body) => request('POST', path, body),
  put: (path, body) => request('PUT', path, body),
  del: (path) => request('DELETE', path),
};
