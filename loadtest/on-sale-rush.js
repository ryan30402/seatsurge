// k6 scenario: an on-sale rush.
//
// Hundreds of buyers go for the same small block of seats at the same moment. Most of
// them must lose. The interesting questions are how fast they are told so, and whether
// the system stays correct while it happens.
//
//   k6 run loadtest/on-sale-rush.js
//   k6 run -e BUYERS=1000 -e ROWS=5 -e SEATS_PER_ROW=10 loadtest/on-sale-rush.js
//
// Start the stack with rate limiting off first (every virtual user shares one IP):
//
//   RATE_LIMIT_ENABLED=false docker compose up --build
//
// Afterwards, prove nothing was oversold:
//
//   docker compose exec -T postgres psql -U seatsurge -d seatsurge < loadtest/verify-invariants.sql

import { check, sleep } from 'k6';
import http from 'k6/http';
import { Counter, Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const API = `${BASE}/api/v1`;
const BUYERS = Number(__ENV.BUYERS || 300);
const ATTEMPTS = Number(__ENV.ATTEMPTS || 5);
const ROWS = Number(__ENV.ROWS || 10);
const SEATS_PER_ROW = Number(__ENV.SEATS_PER_ROW || 20);

const holdsWon = new Counter('holds_won');
const holdsLost = new Counter('holds_lost');
const unexpected = new Counter('unexpected_responses');
const holdDuration = new Trend('hold_duration', true);

// Losing a race for a seat (409) is the system working, not an error.
http.setResponseCallback(http.expectedStatuses(200, 201, 409));

export const options = {
  // Accounts are created and the JVM is warmed up in setup(), which takes a while.
  setupTimeout: '5m',
  scenarios: {
    rush: {
      executor: 'per-vu-iterations',
      vus: BUYERS,
      iterations: ATTEMPTS,
      maxDuration: '3m',
    },
  },
  thresholds: {
    // Anything other than "you got them" or "someone else did" fails the run.
    unexpected_responses: ['count==0'],
    // Buyers find out quickly either way.
    hold_duration: ['p(95)<800'],
    checks: ['rate>0.99'],
  },
};

const json = { 'Content-Type': 'application/json' };

function signIn(email, password) {
  const res = http.post(`${API}/auth/login`, JSON.stringify({ email, password }), { headers: json });
  check(res, { 'signed in': (r) => r.status === 200 });
  return res.json('accessToken');
}

function authorized(token, extra = {}) {
  return { headers: { ...json, Authorization: `Bearer ${token}`, ...extra } };
}

function createEvent(organizer, title, rows, seatsPerRow) {
  const day = 24 * 60 * 60 * 1000;
  const created = http.post(
    `${API}/admin/events`,
    JSON.stringify({
      title,
      venue: 'k6 Arena',
      startsAt: new Date(Date.now() + 30 * day).toISOString(),
      salesStartAt: new Date(Date.now() - 60 * 1000).toISOString(),
      waitingRoomEnabled: false,
      maxTicketsPerOrder: 4,
      sections: [{ name: 'Floor', rows, seatsPerRow, priceCents: 9000 }],
    }),
    authorized(organizer),
  );
  check(created, { 'event created': (r) => r.status === 201 });
  const eventId = created.json('id');

  const published = http.post(`${API}/admin/events/${eventId}/publish`, null, authorized(organizer));
  check(published, { 'event published': (r) => r.status === 200 });

  const seatIds = http.get(`${API}/events/${eventId}/seats`).json('seats').map((seat) => seat.id);
  return { eventId, seatIds };
}

// Creates every buyer account before the clock starts. Password hashing (bcrypt) is
// deliberately CPU-expensive; doing 300 sign-ups during the rush would measure that,
// not the purchase path.
function registerBuyers(count) {
  const stamp = Date.now();
  const tokens = [];
  const batchSize = 10;
  for (let first = 0; first < count; first += batchSize) {
    const requests = [];
    for (let i = first; i < Math.min(first + batchSize, count); i++) {
      requests.push([
        'POST',
        `${API}/auth/register`,
        JSON.stringify({
          email: `buyer${i}-${stamp}@load.seatsurge.dev`,
          password: 'load-test-password',
          displayName: `Buyer ${i}`,
        }),
        { headers: json },
      ]);
    }
    for (const res of http.batch(requests)) {
      check(res, { registered: (r) => r.status === 201 });
      tokens.push(res.json('accessToken'));
    }
  }
  return tokens;
}

// Exercises the same code path on a throwaway event, so the measured run sees a JVM
// that has already compiled its hot paths and opened its connection pools.
function warmUp(organizer, tokens) {
  const { eventId, seatIds } = createEvent(organizer, `Warm-up ${new Date().toISOString()}`, 1, 20);
  for (let round = 0; round < 10; round++) {
    tokens.slice(0, 10).forEach((token, i) => {
      const hold = http.post(
        `${API}/events/${eventId}/holds`,
        JSON.stringify({ seatIds: [seatIds[i]] }),
        authorized(token, { 'Idempotency-Key': `k6-warm-${round}-${i}-${Date.now()}` }),
      );
      if (hold.status === 201) {
        http.post(`${API}/orders/${hold.json('id')}/cancel`, null, authorized(token));
      }
    });
  }
}

// Runs once, before any virtual user starts.
export function setup() {
  const organizer = signIn('organizer@seatsurge.dev', 'organizer123');

  const tokens = registerBuyers(BUYERS);
  warmUp(organizer, tokens);

  const { eventId, seatIds } = createEvent(organizer, `Load test ${new Date().toISOString()}`, ROWS, SEATS_PER_ROW);
  console.log(`event ${eventId}: ${seatIds.length} seats, ${BUYERS} buyers, ${ATTEMPTS} attempts each`);
  return { eventId, seatIds, tokens };
}

function pickSeats(seatIds) {
  const count = 1 + Math.floor(Math.random() * 2);
  const start = Math.floor(Math.random() * (seatIds.length - count + 1));
  // Adjacent seats, like real buyers choose, which also makes requests overlap.
  return seatIds.slice(start, start + count);
}

export default function (data) {
  // Each virtual user is one buyer, with the account that setup() created for it.
  const token = data.tokens[(__VU - 1) % data.tokens.length];

  const idempotencyKey = `k6-${__VU}-${__ITER}-${Date.now()}`;
  const hold = http.post(
    `${API}/events/${data.eventId}/holds`,
    JSON.stringify({ seatIds: pickSeats(data.seatIds) }),
    { ...authorized(token, { 'Idempotency-Key': idempotencyKey }), tags: { name: 'hold' } },
  );
  holdDuration.add(hold.timings.duration);

  if (hold.status === 409) {
    holdsLost.add(1);
  } else if (hold.status === 201) {
    holdsWon.add(1);
    const orderId = hold.json('id');
    if (Math.random() < 0.7) {
      const payment = http.post(`${API}/orders/${orderId}/payments`, null, {
        ...authorized(token),
        tags: { name: 'start payment' },
      });
      const paid = http.post(
        `${API}/mock-gateway/payments/${payment.json('id')}/simulate`,
        JSON.stringify({ outcome: 'SUCCESS' }),
        { ...authorized(token), tags: { name: 'pay' } },
      );
      check(paid, { 'payment confirmed the order': (r) => r.status === 200 && r.json('result') === 'CONFIRMED' });
    } else {
      // Changed their mind: the seats must come straight back for someone else.
      const cancelled = http.post(`${API}/orders/${orderId}/cancel`, null, {
        ...authorized(token),
        tags: { name: 'cancel' },
      });
      check(cancelled, { 'order cancelled': (r) => r.status === 200 });
    }
  } else {
    unexpected.add(1);
    console.error(`unexpected ${hold.status} on hold: ${hold.body}`);
  }

  sleep(Math.random() * 0.3);
}

// Runs once at the end: every seat is accounted for, in exactly one state.
export function teardown(data) {
  const organizer = signIn('organizer@seatsurge.dev', 'organizer123');
  const stats = http.get(`${API}/admin/events/${data.eventId}/stats`, authorized(organizer)).json();
  console.log(`result: ${stats.sold} sold, ${stats.held} on hold, ${stats.available} available`);
  check(stats, {
    'every seat is in exactly one state': (s) => s.sold + s.held + s.available === data.seatIds.length,
  });
}
