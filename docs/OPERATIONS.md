
## Online payments (gateway layer)
- `PaymentGateway` is the interface a real provider adapter (card processor, Fawry, InstaPay) implements; register it as a Spring bean and nothing else changes.
- Without an adapter, CARD/FAWRY/INSTAPAY payments stay `REQUIRES_PROVIDER_CONFIGURATION`. With `PAYMENTS_SANDBOX=true` a pretend provider answers for all three, so the whole flow can be tried without an account.
- A payment is marked paid only by `POST /api/v1/payments/webhooks/{provider}` with header `X-Signature` = hex HMAC-SHA256 of the raw body using `PAYMENT_WEBHOOK_SECRET`. Each `eventId` is processed once; the amount credited is the stored one. Body: `{"eventId","type":"payment.succeeded|payment.failed","paymentId","reason"}`.
- Refunds of gateway payments call the provider first and book the ledger only if the provider accepts.
- Not done: real provider adapters (need merchant accounts and their API/webhook formats).

## Open decisions

- **Cancelled order with cash collected (open, to settle with Mohamed after the demo).** A cancelled or rejected order
  now moves a cash payment still sitting at `PENDING_CASH_CONFIRMATION` to `REFUND_PENDING`, and finance sees it in
  `GET /api/v1/payments/pending` and refunds it with the normal refund action. What is still missing is the fact the
  system cannot tell apart today: whether the office boy actually took the cash before the order was called off. Until
  there is a "cash collected" marker on the payment, a cancelled order where no cash changed hands also shows a refund
  that is owed to nobody. Decide with Mohamed: add the marker, or keep the automatic `REFUND_PENDING`.

## Product rules agreed with the owner (January 2, 2027)

- **One person orders, one order.** A single person placing an order is an ordinary order even when the food is for
  four people. More than one person on the same order makes it a shared order, with one organizer.
- **The organizer is the one the restaurant or the buffet deals with.** He is the payer of the order; on the tab the
  company carries it and collects from him, in cash he settles it himself and the company is not part of it.
- **What the members owe each other is not the company's debt, and cash does not touch the books.** When the order is
  paid in cash, the person who ordered is responsible: he pays the buffet or the restaurant, and he collects from the
  others. The app keeps that as an internal note between them - it does not track who paid whom and it never puts a
  member in debt to the company.
- **Deferred is the company's money, person by person.** When the order is on the tab, the company carries it and
  deducts each member's own share from his salary: there the app must record every participant's share and charge it.
- **The buffet speaks of orders, not reservations.** Every buffet screen says order (طلب / أوردر), never reservation.
