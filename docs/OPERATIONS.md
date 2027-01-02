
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
- **One way of paying cash, whether the order is one person's or a group's.** The person who ordered pays the counter.
  In a group, the organizer hands the money over himself - not each member - and then confirms «استلمت من أحمد» for each
  person, which is what closes that person's amount. Without the confirmation it stands as if the organizer paid for
  him.
- **The app tracks who paid the organizer, on the organizer's account, never as a debt to the company.** The company
  collects from the organizer only, and a member's wallet carries no company debt in the cash case.
- **The buffet works exactly the same way.**
- **Deferred is different: the company pays.** It carries the subsidy and deducts the rest from each person's salary on
  his own, and the report shows it that way.
- **What the organizer hands to the vendor is the total minus the subsidy.** A 100 EGP order with a 5 EGP subsidy per
  participant (10 in all) is paid by the organizer as 90; the vendor takes the 10 from the company on the tab. Each
  participant settles with the organizer his own share minus his subsidy (50 - 5 = 45).
- **«استلمت من فلان» is not a step in the payment.** It is available at any point in the order's life, because the
  organizer may collect from the people first and pay afterwards. The confirmation is what closes that person's amount,
  not the payment, and it is one person at a time: in a group of four the organizer confirms «استلمت من أحمد», then
  «استلمت من علي», then «استلمت من حسين», each closing only that person's amount. Whoever is not confirmed still owes
  his share.
- **The buffet speaks of orders, not reservations.** Every buffet screen says order (طلب / أوردر), never reservation.

## Working with the second branch

`mealflow-enhance` is a second line of work on the same product. After every round, read what is new there, compare it
against `mealflow-improvements`, and take what is right: if a change is sound, does not contradict what is already built
here, and serves the product, it is taken and carried on as usual. Where the two collide - the same Flyway version, the
same endpoint built twice - this branch keeps its own working version and the reason is reported, never merged blind.
