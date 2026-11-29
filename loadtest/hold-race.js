// The "two users click the same seat" test, scaled up.
//
// USERS people (default 300) all try to hold one of HOT_SEATS seats (default 5) at the same moment.
// Correct behaviour: exactly HOT_SEATS requests win (201), every other request is refused (409),
// nothing returns a 5xx, and afterwards no seat has more than one active booking.
//
// Run (backend on localhost:8080 via docker compose):
//   k6 run loadtest/hold-race.js
//   k6 run -e USERS=500 -e HOT_SEATS=10 loadtest/hold-race.js
// Then prove the database is clean:
//   ./loadtest/verify-no-double-booking.sh
//
// Needs a fresh event with enough AVAILABLE seats (the seeded "Neon Nights Live", id 1, is fine).
// Re-running on the same seats? Wait 5 minutes for holds to expire, or use another EVENT_ID.

import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const EVENT_ID = __ENV.EVENT_ID || '1';
const USERS = parseInt(__ENV.USERS || '300', 10);
const HOT_SEATS = parseInt(__ENV.HOT_SEATS || '5', 10);

const won = new Counter('seat_holds_won');
const lost = new Counter('seat_holds_lost_409');
const limited = new Counter('seat_holds_rate_limited_429');
const unexpected = new Counter('seat_holds_unexpected');

export const options = {
  setupTimeout: '300s',
  scenarios: {
    race: { executor: 'per-vu-iterations', vus: USERS, iterations: 1, maxDuration: '2m' },
  },
  thresholds: {
    // Never more winners than contested seats, and (with 300 users on 5 seats) every seat gets won.
    seat_holds_won: [`count==${HOT_SEATS}`],
    // No 5xx, no surprises.
    seat_holds_unexpected: ['count==0'],
  },
};

const JSON_HEADERS = { 'Content-Type': 'application/json' };

export function setup() {
  const seatsRes = http.get(`${BASE}/api/events/${EVENT_ID}/seats`);
  if (seatsRes.status !== 200) throw new Error(`Cannot read event ${EVENT_ID}: HTTP ${seatsRes.status}`);
  const hot = seatsRes.json().filter((s) => s.status === 'AVAILABLE').slice(0, HOT_SEATS).map((s) => s.id);
  if (hot.length < HOT_SEATS) throw new Error(`Event ${EVENT_ID} has only ${hot.length} AVAILABLE seats, need ${HOT_SEATS}`);

  // Create one account per virtual user. Each registers from its own fake client IP: the backend
  // trusts X-Forwarded-For here because docker-compose sets TRUST_FORWARDED_HEADER=true and only
  // publishes port 8080 on localhost. (Registration is rate limited per IP, which is the point.)
  const runId = Date.now();
  const tokens = [];
  for (let start = 0; start < USERS; start += 50) {
    const batch = [];
    for (let i = start; i < Math.min(start + 50, USERS); i++) {
      batch.push(['POST', `${BASE}/api/auth/register`,
        JSON.stringify({ name: `Load ${i}`, email: `load-${runId}-${i}@example.com`, password: 'LoadTest#123' }),
        { headers: { ...JSON_HEADERS, 'X-Forwarded-For': `10.${i >> 8}.${i & 255}.7` } }]);
    }
    http.batch(batch).forEach((r, k) => {
      if (r.status !== 201) throw new Error(`Register failed for user ${start + k}: HTTP ${r.status} ${r.body}`);
      tokens.push(r.json('token'));
    });
  }
  console.log(`Ready: ${tokens.length} users will race for seats ${hot.join(', ')} of event ${EVENT_ID}`);
  return { hot, tokens };
}

export default function (data) {
  const token = data.tokens[(__VU - 1) % data.tokens.length];
  const seatId = data.hot[Math.floor(Math.random() * data.hot.length)];

  const res = http.post(`${BASE}/api/seats/${seatId}/hold`, null, { headers: { Authorization: `Bearer ${token}` } });

  if (res.status === 201) won.add(1);
  else if (res.status === 409) lost.add(1);
  else if (res.status === 429) limited.add(1);
  else {
    unexpected.add(1);
    console.error(`Unexpected response: HTTP ${res.status} ${res.body}`);
  }
  check(res, { 'answered 201 (won) or 409 (lost)': (r) => r.status === 201 || r.status === 409 });
}

export function teardown(data) {
  const seats = http.get(`${BASE}/api/events/${EVENT_ID}/seats`).json().filter((s) => data.hot.includes(s.id));
  const held = seats.filter((s) => s.status === 'HELD').length;
  console.log(`Contested seats now HELD: ${held} of ${data.hot.length}`);
  console.log('Now run ./loadtest/verify-no-double-booking.sh to check the database itself.');
}
