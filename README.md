# orderflow

The backend of an online shop. Customers sign up, browse a catalog and place orders. Payment happens in the
background, and the order updates itself when the payment comes back. It is three Spring Boot services and one
.NET service that talk to each other through Kafka, with PostgreSQL, Redis and JWT sign-in.

![One customer's whole visit, from sign-up to a declined card, ending "All steps passed"](docs/screenshots/01-demo.png)

## Following one order

The screenshots follow one customer, **Amina Wanjiru**, from signing up to her second order, which is declined.
A GitHub Actions workflow ([`screenshots.yml`](.github/workflows/screenshots.yml)) takes them: it starts the real
stack on a fresh runner and runs each command in a real terminal.

### 1. She orders, and the order pays itself

`./scripts/demo.sh` (above) walks through her visit. She orders an electric kettle and two packets of Kericho tea
for **KES 5,097.00**. order-service answers at once with `PENDING_PAYMENT`. Moments later payment-service has
charged her test card, the order reads `PAID`, and a notification and a receipt are waiting for her. Her second order uses
`tok_declined`, a test card that always fails, so it ends as `PAYMENT_FAILED` and the tea goes back in stock.

### 2. Every route is documented

Each service serves its API description at `/swagger-ui.html`. Padlocks mark the routes that need a token.

![Swagger UI for order-service: products, orders and admin routes](docs/screenshots/02-swagger.png)

### 3. Her order travels as events, not calls

order-service never calls payment-service. When Amina orders, the order row and an `OrderCreated` event are saved
in **one database transaction** (the transactional outbox). A relay then copies the event to Kafka.
payment-service charges the card and answers with a `PaymentResult` event, and order-service reads that and updates
the order. Every event is keyed by order id, so all events about one order land on the same partition and arrive
in order. `./scripts/events.sh` prints what is on each topic:

![OrderCreated events on orders.events and PaymentResult events on payments.events](docs/screenshots/03-events.png)

### 4. Her receipt comes from a C# service

`receipt-service` is written in C# on .NET 10. It reads the same two topics in its own consumer group, so it sees
every event without taking any away from the Java services. The payment can arrive before the order (the two topics
are not ordered relative to each other), so it keeps whichever comes first and issues the receipt once it has both.
It checks Amina's token with auth-service's public key, the same way the Java services do, and to anyone else her
receipt doesn't exist.

![Amina's receipt with its lines and total, the service's log line, and 404 for another customer](docs/screenshots/09-receipt.png)

### 5. The catalog comes from Redis

The catalog is public and read far more often than it changes, so order-service keeps each page in Redis for
30 seconds. The first read of a page fills the cache (a fresh entry, `TTL 30`) and later reads are answered from
it. With eight products PostgreSQL is quick too, so both reads take about 10 ms here: the gain is the load taken off
the database, not one request's speed. Each entry is plain JSON, so `redis-cli` can show it.

![Two reads of a catalog page, the cached keys, a fresh TTL and the cached products](docs/screenshots/05-redis.png)

### 6. Her sign-in: tokens rotate, and a copied one is caught

Logging in returns a short-lived access token (15 minutes) and a refresh token. A refresh token works **once**:
using it returns a new pair and retires the old one. If a retired token comes back, someone copied it, so
auth-service revokes every token from that login. The thief and Amina both have to sign in again, and the
service logs it.

![A refresh token used twice: the second attempt is refused and the whole login is revoked](docs/screenshots/06-refresh.png)

### 7. A bot hammers the sign-up form

Sign-up, login and refresh are rate limited per client IP with Bucket4j. The counters live in Redis, so every copy
of auth-service shares them. The sixth sign-up in a minute gets `429` with a `Retry-After` header.

![Seven sign-ups from one IP: five succeed, then 429 Too Many Requests with Retry-After](docs/screenshots/07-rate-limit.png)

### 8. Page 200 of a busy customer's orders

"My orders" uses keyset pagination. Instead of `OFFSET 3980`, which makes PostgreSQL read 4,000 rows and throw away
3,980, the client sends back a cursor (the last row's `created_at` and `id`), and PostgreSQL seeks straight to it
in the `(customer_id, created_at, id)` index. With a million orders loaded, page 200 takes **2.23 ms** with
`OFFSET` and **0.066 ms** with keyset, and the gap widens with every page:

![EXPLAIN ANALYZE: OFFSET sorts 4,000 rows; keyset reads 20 from the index](docs/screenshots/04-paging.png)

## How it's built

```
                       ┌──────────────┐   JWKS (public key)
  client ──JWT──────►  │ auth-service │ ◄───────────────────────┐
         sign-up/login │ users, tokens│                         │
                       └──────┬───────┘                         │
                              │ PostgreSQL "auth"   Redis (rate limits)
                              ▼                                 │
                       ┌───────────────┐  OrderCreated   ┌──────┴──────────┐
  client ──JWT──────►  │ order-service │ ──────────────► │ payment-service │
                       │ catalog,      │   Kafka          │ charge, refund, │
                       │ orders, outbox│ ◄────────────── │ notify, outbox  │
                       └──────┬────────┘  PaymentResult  └──────┬──────────┘
                              ▼              │  both topics      ▼
                 PostgreSQL "orders",        ▼                PostgreSQL "payments"
                 Redis cache        ┌─────────────────────┐
  client ──JWT───────────────────►  │ receipt-service     │ ──► PostgreSQL "receipts"
                                    │ C# / .NET 10        │
                                    └─────────────────────┘
```

## Why it is split this way

| Part | What it owns | Why it is separate |
|---|---|---|
| `auth-service` | users, passwords (bcrypt), refresh tokens, roles | The only service that holds the signing key. The others verify tokens with its public key and never see a password. |
| `order-service` | catalog, stock, orders | Answers the customer fast, and never waits for payment. |
| `payment-service` | payments, refunds, notifications | Slow, failure-prone work (a real provider) is kept off the request path. |
| `receipt-service` | receipts (C#, EF Core) | A second stack reading the same events: the contract is the JSON on the topics, not shared code. |
| `common` | event records, outbox, rate limiter | Shared Java code, but no shared tables: each service has its own database. |

## Run it

Needs Docker. Java 21 and Maven, or the .NET 10 SDK, only for working on the code.

```bash
docker compose up -d --build --wait      # PostgreSQL, Redis, Kafka and the four services
./scripts/demo.sh                        # the walkthrough above
./scripts/events.sh orders.events        # what is on a topic
```

Swagger UI: [auth](http://localhost:8081/swagger-ui.html), [orders](http://localhost:8082/swagger-ui.html),
[payments](http://localhost:8083/swagger-ui.html); receipts' OpenAPI document is at
`http://localhost:8084/openapi/v1.json`. An admin account is created from `ADMIN_EMAIL` and
`ADMIN_PASSWORD` (default `admin@orderflow.local` / `change-me-admin`). PostgreSQL is published on port 55432,
so it never clashes with a local install.

Tests: `mvn verify` for the Java services and `dotnet test --solution receipt-service/ReceiptService.slnx` for
receipts. Both run unit tests, then integration tests against real PostgreSQL and Kafka in Testcontainers.

## API

| Endpoint | |
|---|---|
| `POST /api/auth/register`, `/login`, `/refresh`, `/logout` | Sign-up, tokens, rotation, revocation |
| `GET /api/users/me` | Your profile |
| `GET /api/admin/users`, `PATCH /api/admin/users/{id}/role` | Users and roles (admin) |
| `GET /.well-known/jwks.json` | Public key for verifying tokens |
| `GET /api/products`, `GET /api/products/{id}` | Catalog (public, cached) |
| `POST /api/admin/products`, `PUT /api/admin/products/{id}` | Manage the catalog (admin) |
| `POST /api/orders` | Place an order. Optional `Idempotency-Key` header makes retries safe |
| `GET /api/orders?cursor=&limit=` | Your orders, newest first (keyset) |
| `GET /api/orders/{id}`, `POST /api/orders/{id}/cancel` | One order; cancel while unpaid |
| `GET /api/admin/orders?status=&page=&size=` | All orders with page numbers (admin) |
| `GET /api/payments/order/{orderId}`, `GET /api/notifications` | Payment for an order; your messages |
| `GET /api/receipts/{orderId}`, `GET /api/receipts` | A receipt once paid; your 20 latest (receipt-service, .NET) |

Errors are RFC 9457 problem details. Someone else's order returns `404`, not `403`, so ids can't be probed.

## How I checked it works

28 tests, each aimed at a rule that would be easy to break without noticing:

- **auth-service, 10 integration tests:** sign-up and login, the same email in different case, field-by-field
  validation, wrong password and unknown email giving the same answer, token rotation and reuse detection,
  logout, admin-only routes, bad tokens, the sign-up rate limit, and a JWKS endpoint that never leaks the
  private key.
- **order-service, 5:** an order is priced by the server, published to Kafka and moved to `PAID` by a payment
  event (a duplicate event is ignored); a failed payment returns stock; idempotency keys, ownership, stock limits
  and cancelling; cursor paging visits every order once; cache headers.
- **payment-service, 3:** charge once even when the event is delivered twice, refund on cancel, decline rules.
- **common, 1:** the rate limiter starts and lets traffic through when Redis is down.
- **receipt-service, 9 (xUnit):** a receipt only its owner (or an admin) can read; the payment arriving before the
  order, and each event twice, still giving exactly one receipt; refunds; no receipt for a declined card; no token,
  no receipt; money formatting; and reading Java's nanosecond timestamps, which .NET's parser refuses as they are.

![mvn verify and dotnet test: everything passes](docs/screenshots/08-tests.png)

CI ([`ci.yml`](.github/workflows/ci.yml)) runs `mvn verify` and the .NET tests on every push, then builds the real
images, starts the stack with Docker Compose and runs `./scripts/demo.sh` against it.

### Bugs the checks caught

- **A vulnerable package nobody asked for.** The first build of receipt-service failed, on purpose: warnings are
  errors there, and NuGet flagged `Microsoft.Bcl.Cryptography` 10.0.2 (pulled in by the JWT library) for a
  high-severity advisory. It is now pinned to the fixed 10.0.16.
- **Services refused to start when Redis was slow.** The first full `docker compose up` on a busy machine left
  auth-service and order-service dead: the rate limiter opened its Redis connection at startup with a 500 ms
  timeout, and the handshake took longer. A limiter meant to *fail open* had taken the service down. It now
  connects on first use, and a test points it at a closed port to prove the service still starts.
- **A declined order that was never charged at all.** In one run the demo's second order sat in
  `PENDING_PAYMENT` forever. payment-service had started first and subscribed to `orders.events` before the topic
  existed, so Kafka auto-created it with **one** partition. order-service then raised it to three. The consumer
  only rereads topic metadata every five minutes, so for those minutes it read partition 0 alone, and the order
  had landed on partition 2. Now every service declares every topic it touches with the same partition count, and
  the broker refuses to auto-create topics.
- **A catalog nobody could cache.** Spring Security marks every response `Cache-Control: no-store`, so the API
  gateway in front of this ([edgegate](https://github.com/Maxmuthee/edgegate)) refused to cache the catalog.
  The catalog now says what it means: `public, max-age=30`. A test checks that orders still say `no-store`.

## Decisions

- **Transactional outbox, at-least-once.** An event is never lost and never sent for a change that rolled back.
  It can be delivered twice, so each consumer records event ids it has handled and skips repeats.
- **Prices come from the database.** The client sends product ids and quantities, never prices.
- **Stock is taken in one `UPDATE ... WHERE stock >= :qty`.** Two customers can't both buy the last kettle.
  Products in an order are locked in id order, so two orders can't deadlock each other.
- **Cancel after payment refunds.** Cancelling and paying can race. Both events share a partition, so
  payment-service always sees the charge before the cancel, and refunds when needed.
- **Kafka, or Azure Service Bus.** On Azure, Service Bus topics with sessions keyed by order id give the same
  per-order ordering. The outbox relay is the only code that would change.
- **RS256 with a JWKS endpoint** rather than a shared secret, so a leak in order-service or payment-service can't
  be used to mint tokens.

## What I'd do next

- Deploy to Azure (Container Apps with Azure Database for PostgreSQL and Azure Cache for Redis).
- Publish images to GHCR so the gateway repo can pull them instead of building them.
- Tracing across the Kafka hop with OpenTelemetry.
