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

## Coffee and water subscriptions (migration `V1770`)

A company buys its pantry coffee and water on a monthly contract instead of an employee buying them. The administrator agrees the
supplier, the product, the monthly quantity, the price and the delivery day; the scheduler raises the month's order; the office boy
confirms what actually arrived; the invoice lands on the company account. **Nothing here is ordered by an employee.**

- Contract: `POST/PATCH/GET admin/subscriptions` — product, supplier name, monthly quantity, agreed unit price, delivery day (1-28, so
  February always has one), delivery location, optional named office boy, `ACTIVE|PAUSED|ENDED`. The agreed price is the contract's own,
  not the catalogue price.
- The order: `OfficeSubscriptionScheduler` raises one delivery per contract per month on the delivery day (`app.subscriptions.poll-ms`,
  default 5 minutes). A day the application was down is caught up later in the same month; a month is never raised twice
  (`unique (tenant_id, subscription_id, period_month)`). `POST admin/subscriptions/{id}/raise?month=YYYY-MM` raises it by hand.
- Confirmation: `GET provider/subscriptions/deliveries?status=OPEN`, `POST provider/subscriptions/deliveries/{id}/confirm`
  (`deliveredQuantity`, optional photo, note) or `/skip`. Only the named office boy, or one serving the delivery location, may confirm;
  administrators may too. A quantity far above the contract is refused (`QUANTITY_NOT_BELIEVABLE`).
- What moves: the confirmed quantity goes into pantry stock as a `RESTOCK` on `office.products` (`ref_type = SUBSCRIPTION`), so the
  inventory movements and the low-stock alert work as they do for any other stock. The employees' own orders take it out again.
- Money: the confirmed quantity at the agreed price becomes an invoice (`office.subscription_invoices`) and an append-only entry on the
  company account (`office.company_account_entries`); the employee tabs are never touched. `POST admin/subscriptions/invoices/{id}/pay`
  records what the company paid (TRANSFER, CASH, CHEQUE), `GET admin/company-account` shows the balance. The platform's cut is recorded
  on the company side only, at `office.settings.platform_rate_company`.
- The pantry report (`GET admin/reports`) now carries a `subscriptions` section: contracts, deliveries due/delivered/open, invoiced, paid,
  what the company still owes, and a line per product and supplier with contracted vs delivered quantity.
- Codes: `OFFICE_SERVICES_DISABLED`, `INVALID_TRANSITION`, `QUANTITY_NOT_BELIEVABLE`, `PROVIDER_INVALID`, `PAYMENT_METHOD_NOT_ALLOWED`,
  `NOTHING_TO_RAISE`.
- Open: a short delivery is invoiced short but does not automatically re-order the difference; there is no vendor payout from the platform
  (the company settles the supplier's invoice outside it); the Android screens cover the administrator's contracts, the office boy's
  confirmation and the company account.
