# Office Services & Internal Marketplace

Employees order everyday products from an office boy (provider) inside their own company, ask for products that are not in the catalogue,
and keep a tab (pay later) that is settled weekly or monthly. Module: `com.app.office` (migration `V1610`). All routes are under `/api/v1/office`.

## Roles
| Role | Can |
|---|---|
| any employee | browse, order, cancel/receive their orders, request products, approve/decline a price, read their own account and statements |
| `OFFICE_PROVIDER` (office boy) | see and work orders/requests inside his locations, manage products and stock, propose prices, record collections from employees he serves |
| `COMPANY_ADMIN` | everything above for the company, plus settings, locations, categories, providers, credit limits, refunds (with `FINANCE_ADMIN`), settlements, reports |

A provider with no assigned locations serves the whole company. Assigning a location covers it and everything below it (building -> floor -> desk).
Give an employee the `OFFICE_PROVIDER` role when creating them, then switch them on under *Office settings -> Office boys*.

## Money rules (all enforced on the server)
- Prices come from the catalogue (orders) or from the quotation the employee approved (requests). The client never sends a price.
- `office.ledger_entries` is append-only (a trigger refuses UPDATE and DELETE). Charges are positive; payments and refunds are negative. The balance is the sum, there is no balance column.
- A charge is booked when an order is **delivered** (key `order:<id>:charge`) or a request is delivered (key `request:<id>:charge`). Cancelled and rejected orders never create one. Fixed keys make a retry a no-op.
- "Pay on delivery" books the charge and a full payment in the same transaction. "Tab" leaves it owed.
- Payments (`POST /accounts/{employeeId}/payments`, by office staff only) are spread over the oldest charges first (`payment_allocations`). Paying more than is owed is refused. Same `idempotencyKey` = same payment.
- Refunds (`POST /admin/orders/{id}/refund`, `/admin/requests/{id}/refund`) are separate negative entries pointing at the charge; a refund on an already-paid charge leaves the employee with credit.
- Credit limit: the employee's own limit, else the company default; it counts what is owed plus tab orders/approved requests not delivered yet. `null` = no limit.
- An employee cannot record a payment for themselves (that would let anyone mark their own debt paid).

## On-demand requests
`REQUESTED -> UNDER_REVIEW -> PRICE_PROPOSED (awaiting the employee) -> APPROVED -> PURCHASING -> READY -> DELIVERED`, with `REJECTED`, `UNAVAILABLE`, `CANCELLED`.
Only the employee can move a request to `APPROVED`, and only by naming the current quotation. If the final price differs, `ready` creates a new quotation and the request goes back to `PRICE_PROPOSED`;
nothing is charged until that is approved. Delivery without an approved quotation is refused.

## Orders
`PENDING -> ACCEPTED -> PREPARING -> READY_FOR_DELIVERY -> OUT_FOR_DELIVERY -> DELIVERED`, with `REJECTED` and `CANCELLED`. The employee can cancel until preparing starts and can confirm receipt.
Stock is taken when the order is placed (a guarded `UPDATE ... WHERE stock_qty >= n`, so two buyers never get the last unit) and given back on cancel/reject.
`Idempotency`: send `idempotencyKey`; a repeat returns the first order (200) instead of creating a second (201).

## Endpoints
Employee: `GET settings, locations, categories, products[/{id}]`, `POST orders`, `GET orders[/{id}]`, `POST orders/{id}/cancel|receive`, `POST requests`, `GET requests[/{id}]`,
`POST requests/{id}/approve-price|decline-price|cancel|receive`, `GET account`, `GET account/transactions`, `GET account/statements?period=WEEKLY|MONTHLY&date=`.
Provider: `GET provider/orders`, `POST provider/orders/{id}/accept|reject|prepare|ready|dispatch|deliver|cancel`, `GET provider/requests`, `POST provider/requests/{id}/review|reject|unavailable|quotation|purchase|ready|deliver`,
`GET manage/inventory`, `POST manage/products`, `PATCH manage/products/{id}`, `POST manage/products/{id}/stock`, `GET provider/accounts`, `GET accounts/{employeeId}[/statements]`,
`POST accounts/{employeeId}/payments`, `GET provider/performance`.
Administration: `PUT admin/settings`, `POST/PATCH admin/locations`, `POST/PATCH admin/categories`, `GET/PUT admin/providers[/{employeeId}]`, `PUT admin/accounts/{employeeId}/credit-limit`,
`POST admin/orders/{id}/refund`, `POST admin/requests/{id}/refund`, `GET admin/settlements?period=&date=`, `GET admin/reports?from=&to=`.
Errors carry a code in the message: `OFFICE_SERVICES_DISABLED`, `OUT_OF_STOCK`, `PRODUCT_UNAVAILABLE`, `CREDIT_LIMIT_EXCEEDED`, `PAYMENT_METHOD_NOT_ALLOWED`, `INVALID_TRANSITION`, `QUOTATION_OUTDATED`,
`NO_APPROVED_PRICE`, `PAYMENT_EXCEEDS_OUTSTANDING`, `REFUND_EXCEEDS_CHARGE`.

## Isolation and audit
Every table has `tenant_id`, every query filters by it, and `V1610` adds the same row-level-security policy as `V1600` (switch it on with `RLS_ENABLED=true`).
Audited: price changes, stock changes, order and request state changes, quotations, price approvals/declines, payments, refunds, credit limits, provider assignments.
Notifications use the existing module (`OfficeNotification` -> `OFFICE_UPDATE`), in Arabic and English.

## Configuration
Nothing new to configure. Office Services are **off** for a company until an administrator turns them on (*Office settings*). `app.business-zone` (default Africa/Cairo) defines statement days.

## Known limits
Product and request pictures are links (`http/https`), there is no file upload yet. No external payment provider (out of scope): collections are recorded by staff.
Settlement periods are computed from the ledger on demand, not closed and snapshotted. Android has no screen for the company settlement overview or the reports yet (the API has them).
