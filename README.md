# MealFlow backend (Spring Boot modular monolith)

Java 21, Spring Boot 4.1.2, Spring Modulith 2.1.1, PostgreSQL 16, Flyway, JWT (HS256, Spring Security resource server).

Implemented modules: **identity** (login, refresh tokens, password reset, rate limiting), **company** (tenants, departments,
employees, subsidy policies, allowance), **vendor** (vendors, menus, modifiers), **pricing** and **cost allocation** (subsidy and
sharing rules), **ordering** (quote, place with idempotency, status transitions, group/shared orders, order calls), **payment**
(gateway SPI, sandbox provider, signed webhooks, vendor settlements), **ledger**, **notification** (in-app, preferences, push
outbox), **ai** (assistant with safe tools, drafts), **inventory** (stock, recipes), **buffet** (sessions, items, reservations),
**delivery** (driver assignment, live position, ETA, tracking events), **office** (internal marketplace, requests, credit
accounts), **nutrition**, **reporting**, **audit**.

The module table in `docs/MODULES.md` and the per-increment notes in `docs/DEVELOPMENT_STATUS.md` are the source of truth for
what each module owns; a module is only listed above when it has a controller and a service behind it.

## Run locally
Database only, app from your IDE or Maven:
```bash
docker compose up -d            # backend/docker-compose.yml: PostgreSQL
SPRING_PROFILES_ACTIVE=dev mvn spring-boot:run
```
Whole stack in containers (from the repository root):
```bash
export JWT_SECRET='replace-with-32+-random-characters'
docker compose up --build       # API on :8080, health and Prometheus metrics on :8081 inside the container network
```
Profiles: `dev` (seed data, dev secret), `staging` and `prod` (JSON logs, no error details; all secrets from the environment).
The `dev` profile seeds an account for every role (`root@`, `admin@`, `employee@`, `employee2@`, `vendor@`, `driver@`, `buffet@`, `finance@`, `office@` at `demo.local`, plus `root@mealflow.local`), all with password `ChangeMe-123!`, and demo data for every feature. See `docs/TESTING_GUIDE.md`. In any other profile set `JWT_SECRET`
(32+ characters); there is deliberately no default.

```bash
curl -s localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"employee@demo.local","password":"ChangeMe-123!"}'
curl -s localhost:8080/api/v1/employees/me -H "Authorization: Bearer <token>"
```

## Endpoints
| Method | Path | Who |
|---|---|---|
| POST | /api/v1/auth/login | public |
| POST | /api/v1/companies | SUPER_ADMIN |
| GET | /api/v1/employees/me | any user |
| GET, POST | /api/v1/employees | COMPANY_ADMIN |
| GET | /api/v1/departments | any user |
| POST | /api/v1/departments | COMPANY_ADMIN |
| POST, GET | /api/v1/subsidy-policies | COMPANY_ADMIN |
| DELETE | /api/v1/subsidy-policies/{id} | COMPANY_ADMIN (deactivates) |
| POST | /api/v1/quotes | any user: price and subsidy breakdown for given line totals |
| GET | /api/v1/vendors, /vendors/{id}/menu | any user |
| POST | /api/v1/vendors, /vendors/{id}/categories, /vendors/{id}/items; PATCH /menu-items/{id}, /vendors/{id}/active | COMPANY_ADMIN, VENDOR_MANAGER |
| POST | /api/v1/orders/quote | any user: exact price the order would be charged (same code path as placing it) |
| POST | /api/v1/orders (Idempotency-Key header) | any user: place an order |
| GET | /api/v1/orders/mine, /orders/{id} | owner (or staff for {id}) |
| POST | /api/v1/orders/{id}/cancel-mine | owner, only while SUBMITTED |
| GET | /api/v1/orders?status= | COMPANY_ADMIN, VENDOR_MANAGER |
| POST | /api/v1/orders/{id}/accept\|reject\|prepare\|ready\|deliver\|cancel | COMPANY_ADMIN, VENDOR_MANAGER |

## Tests
`mvn test` runs the architecture tests, domain unit tests and the end to end tenant isolation tests
(the last need Docker for Testcontainers).

## Known gaps
- Refresh tokens and password reset exist in the identity module; the Android app does not use refresh yet, so a session ends when the access token expires.
- Tenant isolation is by explicit `tenant_id` parameters in every repository method. Row-level security
  and a Hibernate tenant filter are planned as a second layer.
- Company configs, the audit log, idempotency keys and the ledger are implemented with the money modules.
- Production bootstrap of the first SUPER_ADMIN is not implemented (dev seeder only).

## Notifications and assistant configuration
| Setting | Meaning |
|---|---|
| `app.push.fcm.enabled=true`, `FCM_SERVICE_ACCOUNT_FILE` | Real push messages through Firebase (otherwise push is only logged; in-app notifications always work) |
| `app.ai.provider=anthropic`, `ANTHROPIC_API_KEY`, `app.ai.anthropic.model` | Optional language-model assistant using the same safe tools (default is the built-in assistant) |

Endpoints added: `/api/v1/notifications...`, `/api/v1/me/device`, `/api/v1/group-orders/{id}/messages|nudge`, `/api/v1/ai/chat|history|drafts/{id}/confirm`.


### Optional SMTP password-reset delivery

The password-reset API always responds generically. To deliver the one-time reset code, configure:
`MAIL_ENABLED=true`, `SMTP_HOST`, `SMTP_PORT`, `MAIL_FROM`, and optionally `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_AUTH=true`, and `SMTP_STARTTLS=true`.
When SMTP is disabled, reset emails remain queued in `identity.email_outbox`; do not enable the feature in production without a real mail provider and monitored delivery.
