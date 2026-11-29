# ShowSeat

Event ticket booking where **two people can never get the same seat**, even when hundreds click at the same instant. Seats update live on every screen, and bots are throttled by a rate limiter written from scratch.

![Live seat map: another user's hold turns the seat grey](docs/screenshots/live-seat-map.png)

| Events | My tickets | Mobile |
|---|---|---|
| ![Events](docs/screenshots/events.png) | ![Tickets](docs/screenshots/tickets.png) | <img src="docs/screenshots/mobile.png" width="220" alt="Mobile seat map"> |

## What it does

- Browse events and a **live seat map**. When anyone holds, releases or buys a seat, every open browser updates within milliseconds (WebSocket).
- Click a seat to **hold it for 5 minutes**. A countdown runs, and unpaid holds are released automatically.
- Pay with a **mock payment** (UPI, card or net banking). A declined payment keeps your seat held so you can retry.
- Every booking follows a **state machine**: `HELD → PAID → CONFIRMED`, or `HELD → EXPIRED`.
- **JWT auth with roles.** Admins create events (which generate their seat grid); users book.
- Booking endpoints are protected by a **Redis token-bucket rate limiter**.

## Architecture

```mermaid
flowchart LR
  B[Browser<br/>plain JS] -- "REST /api" --> N[nginx]
  B <-- "WebSocket /ws (STOMP)" --> N
  N --> S[Spring Boot]
  S -- "source of truth" --> M[(MySQL)]
  S -- "seat holds, rate limit buckets" --> R[(Redis)]
```

MySQL is the **source of truth**. Redis only handles two temporary jobs: seat holds (a lock that expires on its own) and rate-limit buckets. Losing Redis can slow the app down or weaken bot protection, but it can never cause a double booking.

### How a seat hold works

```mermaid
sequenceDiagram
  participant U as User
  participant API as Spring Boot
  participant R as Redis
  participant DB as MySQL
  participant WS as Other browsers
  U->>API: POST /api/seats/42/hold
  API->>API: token bucket check (429 if empty)
  API->>R: SET hold:seat:42 userId NX EX 300
  alt another user already holds it
    R-->>API: nil
    API-->>U: 409 seat just taken
  else this user wins
    R-->>API: OK
    API->>DB: INSERT booking (HELD) + UPDATE seat (@Version)
    DB-->>API: committed
    API-->>WS: /topic/events/1/seats {seat 42, HELD}
    API-->>U: 201 booking with expiresAt
  end
```

### Three layers stop a double booking

| Layer | Mechanism | What it stops |
|---|---|---|
| 1. Redis | `SET key value NX EX 300`: one atomic winner, then rejection in microseconds | The thundering herd never reaches the database |
| 2. Optimistic locking | `@Version` on `Seat`: every update is `... WHERE id = ? AND version = ?` | Two transactions that read the same seat cannot both write it |
| 3. Unique constraint | `UNIQUE(active_seat_id)` on `bookings`, set to the seat id while a booking is active and `NULL` once it expires | The database itself refuses a second active booking for a seat |

Layers 2 and 3 work even if Redis is down. `BookingFlowTest` proves it by switching the Redis layer off and racing 50 users for one seat.

### Booking state machine

```mermaid
stateDiagram-v2
  [*] --> HELD: hold seat
  HELD --> PAID: payment succeeds
  PAID --> CONFIRMED: ticket issued
  HELD --> EXPIRED: 5 minutes pass, or user releases
  CONFIRMED --> [*]
  EXPIRED --> [*]
```

`BookingStatus.canTransitionTo` is the only place that decides which jumps are legal, and `Booking.transitionTo` is the only way to change a status. Expiry is handled three ways: a scheduled job every 10 seconds, lazily when someone clicks a seat whose hold already ran out, and the Redis key's own TTL.

### Rate limiter (token bucket, written from scratch)

`@RateLimit(name = "hold", capacity = 8, refillPerSecond = 1)` on a controller method gives each user a bucket of 8 tokens that refills at 1 per second. The algorithm is a Lua script ([`token_bucket.lua`](backend/src/main/resources/scripts/token_bucket.lua)) executed **atomically inside Redis**, so it stays correct when thousands of requests arrive together. A rejected request gets `429` with a `Retry-After` header. Every response carries `X-RateLimit-Limit` and `X-RateLimit-Remaining`, which the UI shows as a small meter. If Redis is unreachable the limiter fails open and logs a warning.

## Tech stack

| Part | Choice |
|---|---|
| Backend | Java 17, Spring Boot 3.5, Spring Security (JWT), Spring Data JPA, Flyway, Springdoc OpenAPI |
| Database | MySQL 8.4 |
| Redis | Seat holds and rate limiting only |
| Real time | WebSocket with STOMP (`/ws`, topic `/topic/events/{id}/seats`) |
| Frontend | Plain JavaScript (ES modules), no build step, self-hosted fonts |
| Infra | Docker, docker compose, nginx |
| Tests | JUnit 5, Mockito, Spring Boot Test with H2, k6 load tests |
| CI | GitHub Actions |

## Run it

You need Docker with Compose.

```bash
docker compose up --build
```

| What | Where |
|---|---|
| App | http://localhost:3000 |
| API docs (Swagger) | http://localhost:3000/swagger-ui.html |

Demo accounts (created on first start while `SEED_DATA=true`):

| Role | Email | Password |
|---|---|---|
| User | `demo@showseat.dev` | `Demo@1234` |
| Admin | `admin@showseat.dev` | `Admin@123` |

Try it with two browsers (or one normal and one private window): log in as different users, open the same event, and click a seat in one window. It turns grey in the other.

Copy `.env.example` to `.env` to change passwords. **Before exposing this anywhere real:** set a long random `JWT_SECRET`, set `SEED_DATA=false`, and put HTTPS in front.

### Running the backend from your IDE

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d mysql redis
cd backend && mvn spring-boot:run
# in another terminal, serve the frontend and point it at the backend:
cd frontend && python3 -m http.server 5500     # then edit js/config.js (see the comment inside)
```

## API

All errors share one JSON shape: `{ timestamp, status, error, message, path, fieldErrors? }`.

| Method | Path | Who | Notes |
|---|---|---|---|
| POST | `/api/auth/register` | public | Creates a USER, returns a JWT. Rate limited per IP |
| POST | `/api/auth/login` | public | Rate limited per IP |
| POST | `/api/auth/logout` | user | Revokes the token you called it with (see below) |
| GET | `/api/auth/me` | user | |
| GET | `/api/events` | public | Upcoming events with live availability |
| GET | `/api/events/{id}` | public | |
| GET | `/api/events/{id}/seats` | public | Seat map with each seat's status |
| POST | `/api/events` | admin | Also generates the seat grid |
| PUT / DELETE | `/api/events/{id}` | admin | Delete is refused if bookings exist |
| POST | `/api/seats/{id}/hold` | user | Rate limited: burst 8, then 1 per second |
| POST | `/api/bookings/{id}/pay` | user | Body `{ "method": "UPI", "simulateFailure": false }` |
| DELETE | `/api/bookings/{id}` | user | Release a held seat early |
| GET | `/api/bookings/me` | user | Newest first |

Status codes you will see: `201` hold created, `400` validation, `401` not logged in, `402` payment declined, `403` not allowed, `404` not found, `409` seat taken or seat limit reached, `410` hold expired, `429` slow down.

## Tests

```bash
cd backend && mvn test
```

| Test | What it proves |
|---|---|
| `BookingStatusTest` | Only the documented state transitions are allowed |
| `BookingServiceTest` | Unit tests with mocks: Redis loser never touches the database, a database rejection returns the Redis claim, seat limit, started events, declined payments |
| `BookingFlowTest` | Real schema on H2: **50 concurrent users, exactly 1 wins**; same race with Redis switched off; full HELD → CONFIRMED flow; expiry by cleanup job and lazily; late payment gets 410 |
| `SecurityAndRateLimitTest` | Who may call what, validation errors, `429` with `Retry-After` |
| `TokenBucketRedisTest` | The real Lua script on a real Redis, including 100 concurrent requests on a bucket of 10 letting exactly 10 through. Skipped automatically if no Redis is reachable (`docker run --rm -p 6379:6379 redis:7-alpine`) |

## Load test

[k6](https://k6.io/docs/get-started/installation/) scripts live in [`loadtest/`](loadtest). With the stack running:

```bash
k6 run loadtest/hold-race.js                 # 300 users race for 5 seats
k6 run -e USERS=500 -e HOT_SEATS=10 loadtest/hold-race.js
./loadtest/verify-no-double-booking.sh       # asks MySQL directly
k6 run loadtest/rate-limit.js                # one user hammering at 30 req/s
```

`hold-race.js` fails its thresholds unless **exactly** `HOT_SEATS` requests win and nothing returns a 5xx. `verify-no-double-booking.sh` then checks the database for any seat with more than one active booking. Re-running on the same seats needs another `EVENT_ID` or a 5 minute wait for holds to expire.

### Results

Run it on your machine and record your own numbers here:

| Run | Users | Contested seats | Won (201) | Refused (409) | Server errors | Double bookings |
|---|---|---|---|---|---|---|
| _fill in_ | | | | | | |

## Project layout

```
backend/    Spring Boot app (Maven)
  src/main/java/com/showseat/
    auth/       JWT, security rules, login and register
    booking/    the hold / pay / expire engine, state machine, Redis hold store
    ratelimit/  @RateLimit annotation, interceptor, Redis token bucket
    realtime/   WebSocket config and seat update publisher
    event/ seat/ payment/ user/ config/ common/
  src/main/resources/
    db/migration/V1__init.sql     schema (Flyway)
    scripts/*.lua                 token bucket and safe release scripts
frontend/   plain JS app, served by nginx
loadtest/   k6 scripts and the double booking check
docs/       screenshots and interview notes
```

## Design decisions and limits

- **Flyway owns the schema.** Hibernate never changes tables (`ddl-auto: none`), so the unique index and `@Version` column exist exactly as written in the migration.
- **No database transaction stays open while talking to the payment provider.** The charge happens first, then one short transaction records it and moves the booking forward. If the hold ran out in between, the payment is recorded as `REFUNDED`.
- **The per-user seat limit is checked before the insert,** so two simultaneous requests from one user could briefly exceed it by one. The seat itself can never be double booked.

### Logout and the placeholder secret

- Every JWT carries a unique `jti`. `POST /api/auth/logout` stores it in Redis as `jwt:revoked:<jti>` with a TTL equal to the token's remaining life, and the auth filter rejects revoked tokens. The list cleans itself up because entries expire when the token would have.
- If Redis is down, revocation fails open like the hold store and the rate limiter do: the app keeps working, and a logged-out token stays valid until it expires.
- The app warns on startup if `JWT_SECRET` is a placeholder. Set `REQUIRE_STRONG_SECRET=true` (and a real secret, e.g. `openssl rand -base64 48`) and it refuses to start with a placeholder.

## Metrics

`/actuator/prometheus` exports JVM and HTTP metrics plus these business counters:

| Metric | Meaning |
|---|---|
| `showseat_holds_total{result="won"}` | Seat holds that got the seat |
| `showseat_holds_total{result="lost"}` | Holds rejected because someone else was first |
| `showseat_holds_expired_total` | Holds released because nobody paid in time |
| `showseat_bookings_confirmed_total` | Paid and confirmed tickets |
| `showseat_ratelimit_rejected_total{rule}` | Requests answered with 429, per rule |

After a load test, `won` should equal the number of hot seats, which is a second proof of zero double bookings next to the database check.

To see them in Prometheus: `docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up --build`, then open http://localhost:9090. nginx does not proxy `/actuator/prometheus` and the backend port is bound to localhost only, so it is not reachable from other machines. Lock it down before exposing the backend port.

## Known limitations and next steps

These are deliberate trade-offs for a single-instance portfolio project, and what I would do next.

| Limitation | Why it matters | What I would do |
|---|---|---|
| **No refresh tokens.** Access tokens last 2 hours; logout revokes them, but there is no silent renewal | A user is logged out after 2 hours | Short-lived access token plus a rotating refresh token |
| **Token is kept in `localStorage`** | Any XSS bug could read it | Refresh token in an `httpOnly`, `SameSite` cookie, access token in memory only, plus CSRF protection on the refresh endpoint |
| **The WebSocket broker is in memory** | With more than one backend instance, a client only hears about changes handled by its own instance | Relay through Redis pub/sub or a STOMP broker such as RabbitMQ |
| **Payments are mocked** | No real money, so no idempotency keys, webhooks or real refunds | Extract a `PaymentGateway` interface and add a Razorpay test-mode implementation (the mock stays the default): server-created order, HMAC signature check against the stored order id, webhook as backup |
| **The per-user seat limit is checked before the insert** | Two simultaneous requests from one user could briefly exceed it by one (the seat itself can never be double booked) | Count inside the transaction, or keep a per-user Redis counter |
