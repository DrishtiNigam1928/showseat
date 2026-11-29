# Talking about ShowSeat in interviews

## The 30 second version

"ShowSeat is an event ticketing app. The hard part is that when hundreds of people click the same seat, exactly one must get it. I solved it in layers: a Redis `SET NX EX` lock gives one atomic winner and rejects everyone else in microseconds, optimistic locking and a unique constraint in MySQL make a double booking impossible even if Redis fails, and a scheduler releases holds that expire. Seat changes are pushed to every browser over WebSocket, and bots are throttled by a token bucket rate limiter I wrote as a Lua script in Redis."

## Questions to expect, and honest answers

**Why Redis if MySQL already prevents double booking?**
MySQL alone would work, but every contender would hit it with a transaction that is bound to fail. Redis rejects the 499 losers cheaply, so the database only sees about one request per seat. It is a speed optimisation, not the source of truth.

**What happens if Redis goes down?**
Hold acquisition falls back to "allow", so the database layers decide: the unique index on `active_seat_id` and the `@Version` check still allow exactly one winner. The rate limiter fails open. `BookingFlowTest` covers this by running the same 50 user race with the Redis layer switched off.

**Why a unique index on `active_seat_id` and not on `seat_id`?**
Old EXPIRED bookings must stay in the table as history. `active_seat_id` equals the seat id while a booking is active and becomes `NULL` when it expires. MySQL allows many NULLs in a unique index but only one of each value, so the constraint means "one active booking per seat".

**Optimistic or pessimistic locking?**
Optimistic. Conflicts on one seat are brief and the loser should simply be told "taken", not wait in a queue holding a row lock. Pessimistic locks would also hold connections while threads wait.

**Why is the rate limiter a Lua script?**
A token bucket needs read, refill, consume and write as one step. Done as separate Redis calls from Java, two requests could both read "1 token left" and both pass. A script runs atomically inside Redis. It also uses Redis's clock, so application servers with skewed clocks cannot cheat. `TokenBucketRedisTest` fires 100 concurrent requests at a bucket of 10 and expects exactly 10 to pass.

**Why a token bucket and not a fixed window?**
A fixed window lets a client send a full quota at the end of one window and again at the start of the next. A token bucket allows a controlled burst (the capacity) and then a steady rate (the refill).

**How do holds expire?**
Three ways working together: the Redis key's TTL, a scheduled job every 10 seconds, and a lazy check when someone clicks a seat whose hold has run out. If two backend instances expire the same booking, optimistic locking on the booking makes the second one back off.

**Why a state machine?**
One enum decides which transitions are legal, and one method is the only way to change a status. That makes impossible states (EXPIRED → PAID) impossible, and `BookingStatusTest` documents the rules.

**Why STOMP over WebSocket instead of SSE?**
Updates only flow server to client, so SSE would have been enough. I chose STOMP because it gives topics and a clear path to more features (a waiting room, notifications). Its limit is the in-memory broker: with several instances I would relay through Redis pub/sub or RabbitMQ.

**What would you improve next?**
Idempotency keys and real refunds for payments, a refresh-token flow, a waiting-room queue for very popular events, Redis pub/sub for multi-instance WebSockets, and metrics (Micrometer and Grafana) to watch hold conflicts and 429s.

## Resume bullets

Replace the `[ ]` values with numbers from **your own** `k6` run (see the README's results table). Do not claim numbers you did not measure.

- Built **ShowSeat**, a full-stack event ticketing platform (Spring Boot, MySQL, Redis, WebSocket, Docker) with JWT role-based auth, a live seat map and a mock payment flow.
- Prevented double booking with three layers (Redis `SET NX EX` holds, optimistic locking, and a database unique constraint); load tested with **[N] concurrent users** on **[M] seats** with **zero double bookings** and **[X] server errors**.
- Implemented a **token-bucket rate limiter from scratch** as an atomic Redis Lua script behind a `@RateLimit` annotation, returning `429` with `Retry-After` to bots.
- Modelled bookings as a state machine (`HELD → PAID → CONFIRMED`, `HELD → EXPIRED`) with scheduled and lazy hold expiry; pushed seat updates to all clients over STOMP WebSocket.
- Containerised the stack with Docker Compose (MySQL, Redis, Spring Boot, nginx); wrote JUnit/Mockito/H2 tests including a 50-thread concurrency test, and a GitHub Actions pipeline.
