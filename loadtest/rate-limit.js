// One user hammers the booking endpoint far faster than a human could.
// Correct behaviour: the first requests (the bucket's burst) are answered normally, the rest get
// 429 Too Many Requests with a Retry-After header, and the server never errors.
//
// Run:  k6 run loadtest/rate-limit.js

import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const EVENT_ID = __ENV.EVENT_ID || '1';

const limited = new Counter('rate_limited_429');
const allowed = new Counter('allowed_through');
const missingRetryAfter = new Counter('429_without_retry_after');
const unexpected = new Counter('unexpected_status');

export const options = {
  scenarios: {
    bot: {
      executor: 'constant-arrival-rate',
      rate: 30,            // 30 requests per second from ONE user (bucket: burst 8, then 1 per second)
      timeUnit: '1s',
      duration: '10s',
      preAllocatedVUs: 20,
    },
  },
  thresholds: {
    rate_limited_429: ['count>200'],
    '429_without_retry_after': ['count==0'],
    unexpected_status: ['count==0'],
  },
};

export function setup() {
  const reg = http.post(`${BASE}/api/auth/register`,
    JSON.stringify({ name: 'Bot', email: `bot-${Date.now()}@example.com`, password: 'LoadTest#123' }),
    { headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': `10.250.${Math.floor(Math.random() * 250)}.9` } });
  if (reg.status !== 201) throw new Error(`Register failed: HTTP ${reg.status} ${reg.body}`);
  const seat = http.get(`${BASE}/api/events/${EVENT_ID}/seats`).json().find((s) => s.status === 'AVAILABLE');
  return { token: reg.json('token'), seatId: seat.id };
}

export default function (data) {
  const res = http.post(`${BASE}/api/seats/${data.seatId}/hold`, null, { headers: { Authorization: `Bearer ${data.token}` } });
  if (res.status === 429) {
    limited.add(1);
    if (!res.headers['Retry-After']) missingRetryAfter.add(1);
  } else if (res.status === 201 || res.status === 409) {
    allowed.add(1);
  } else {
    unexpected.add(1);
  }
  check(res, { 'never a 5xx': (r) => r.status < 500 });
}
