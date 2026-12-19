
## Increment 04
- Verified on GitHub Actions (backend `mvn verify` with Testcontainers and Android debug build both green). Fixed along the way: refresh-token insert (java.time.Instant is not a JDBC type), Jackson 3 strict primitives, group-order transactions, module boundaries.
- Payments: gateway SPI, sandbox provider, signed idempotent webhook, gateway refunds (`V1520`, `PaymentWebhookTests`, `WebhookSignatureTests`).
- Shared orders refuse items with a required size/option (`OPTIONS_REQUIRED`) instead of ordering them without it. Full option support in shared orders still needs line keys of (item, options) in the domain, rules, costing, persistence and screens.
- Android: date/time pickers replace typed dates (buffet, poll, shared order deadline, recurring order, vendor settlements); card spacing, typography and status pills.
- Still open: real provider adapters, ledger posting of vendor payouts (needs a commission account and a decision on the source account), Android feature modules, maps/ETA.
