
## Online payments (gateway layer)
- `PaymentGateway` is the interface a real provider adapter (card processor, Fawry, InstaPay) implements; register it as a Spring bean and nothing else changes.
- Without an adapter, CARD/FAWRY/INSTAPAY payments stay `REQUIRES_PROVIDER_CONFIGURATION`. With `PAYMENTS_SANDBOX=true` a pretend provider answers for all three, so the whole flow can be tried without an account.
- A payment is marked paid only by `POST /api/v1/payments/webhooks/{provider}` with header `X-Signature` = hex HMAC-SHA256 of the raw body using `PAYMENT_WEBHOOK_SECRET`. Each `eventId` is processed once; the amount credited is the stored one. Body: `{"eventId","type":"payment.succeeded|payment.failed","paymentId","reason"}`.
- Refunds of gateway payments call the provider first and book the ledger only if the provider accepts.
- Not done: real provider adapters (need merchant accounts and their API/webhook formats).

## Open decisions

- None on cash refunds. Decided: whoever takes the cash (the restaurant or the order's driver) confirms it at
  `/api/v1/payments/cash-desk`; only confirmed money is owed back on cancellation, and the same person confirms the return.
