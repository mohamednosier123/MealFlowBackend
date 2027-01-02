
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
