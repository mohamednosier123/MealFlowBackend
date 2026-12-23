
## Increment 04
- Verified on GitHub Actions (backend `mvn verify` with Testcontainers and Android debug build both green). Fixed along the way: refresh-token insert (java.time.Instant is not a JDBC type), Jackson 3 strict primitives, group-order transactions, module boundaries.
- Payments: gateway SPI, sandbox provider, signed idempotent webhook, gateway refunds (`V1520`, `PaymentWebhookTests`, `WebhookSignatureTests`).
- Shared orders now support sizes, add-ons and choices (superseded the temporary refusal, see Increment 05).
- Android: date/time pickers replace typed dates (buffet, poll, shared order deadline, recurring order, vendor settlements); card spacing, typography and status pills.
- Still open: real provider adapters, ledger posting of vendor payouts (needs a commission account and a decision on the source account), Android feature modules, maps/ETA.

## Increment 05 (all verified green on GitHub Actions)
- Shared orders with options: line key = item + chosen options, priced on the server, kitchen sees separate lines per variant, members and the vendor see the choices (`V1530`, `GroupOrderOptionsTests`). Android picker per line.
- Vendor settlements now book the payout in the ledger when marked PAID (per order: amount minus commission, out of PAYMENT_CLEARING; the commission stays in VENDOR_PAYABLE until finance books it). `VendorSettlementTests` covers preview, create, approve, pay, double-settle refusal, void refusal and CSV.
- Delivery: company delivery location (`V1540`, `PUT/GET /api/v1/company/delivery-destination`), live ETA from every driver position (`EtaCalculator`: straight line x 1.3 at `DELIVERY_AVERAGE_SPEED_KMH`, default 25; not a routing engine). Tracking returns `etaMinutes` and `distanceMeters`; Android shows "about N min" and has a screen to set the location.
- Still open: real provider adapters (card, Fawry, InstaPay need merchant accounts), booking the commission as income, Android feature modules, turn-by-turn maps and traffic-aware ETA.

## Increment 06: Office Services & Internal Marketplace
Backend (`com.app.office`, `V1610`) and Android (employee flow, office dashboard, admin setup) implemented; see `docs/OFFICE_SERVICES.md`. Verified on GitHub Actions: backend `mvn verify` (OfficeServicesTests 14 scenarios on a real PostgreSQL,
OfficeRulesTests) and the Android debug build both green. Not covered by automated tests: the Android Office screens (no UI tests), file uploads (not implemented), RLS for the office tables with an ordinary role.
