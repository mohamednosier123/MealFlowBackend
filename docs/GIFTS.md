# Gifts and occasions

One campaign is one occasion: Ramadan, Eid, Sham El-Nessim, a birthday. It is deliberately small - one item, one supplier, one
delivery date - because a company of 100-300 people needs to raise the gift in time, not to browse a catalogue of occasions.

## The flow

1. **The administrator raises the campaign** (`POST /api/v1/gifts/campaigns`): occasion, item, quantity per person, delivery date,
   and who receives it - everyone, one department, or an explicit list. The recipient list is fixed at creation, so a later move
   between departments cannot change who got a gift. Office boys are told a campaign needs a quote.
2. **One supplier quotes** (`POST /api/v1/gifts/campaigns/{id}/quotes`): a supplier of the company, a unit price and a promised
   date. The total is computed on the server from the unit price and the number of gifts; a client can never send a total. A new
   quote supersedes the open one, so the approved amount can never quietly become a different amount.
3. **The administrator approves that exact quote** (`.../quotes/{quoteId}/approve`). This is the only way the company becomes
   committed. It records the approved total on the campaign, the platform's margin on the supplier side, and creates a draft
   vendor settlement - the same gross / commission / net the finance team already approves and pays for restaurants. Only an
   administrator may approve; the office boy cannot.
4. **The office boy receives the goods** (`.../receive`) and **records who got what** (`.../handouts`), one person at a time. The
   last hand-over completes the campaign; an undo reopens it. A hand-over cannot be recorded twice for the same person.
5. **A reminder** goes to the administrators `reminderLeadDays` (default 7) days before the delivery date at 9am, while the
   campaign still has no approved price. Each campaign is reminded once; a failed send releases the claim for the next run.

## Money

- The **company account** carries the approved total, which is the final price the company pays. That is all the company sees:
  the campaign view has no margin field and no endpoint the company can call reports one.
- The **platform's margin** comes off the supplier side: `app.gifts.margin-rate` (default 0.08) of the total. Only a super
  administrator may override it for one campaign, and the platform's own report of what it earns is
  `GET /api/v1/gifts/platform/margins` (super administrator only).
- The supplier is paid `total - margin` through the existing settlement screen, where the commission is recorded. Cancelling a
  campaign voids the draft settlement, so nothing is left dangling and the source is freed. Once finance has actually paid the
  supplier, the campaign cannot be cancelled any more: that has to be a reversal finance makes, not a button on the campaign.
- A campaign whose settlement was voided never earned the platform anything, so the platform's margin report leaves it out.

## Suppliers

A gift supplier is a vendor of type `GIFT_SHOP`. `GET /api/v1/vendors` (the list employees order from) leaves gift shops out;
`GET /api/v1/vendors?type=GIFT_SHOP` lists them and `?type=ALL` lists everything. A company administrator adds one through the
usual vendor endpoint, and only a gift shop can quote on a campaign.

## Endpoints

- `POST /api/v1/gifts/campaigns` - raise a campaign (COMPANY_ADMIN, SUPER_ADMIN)
- `GET /api/v1/gifts/campaigns?status=` - list (administrators and office boys)
- `GET /api/v1/gifts/campaigns/{id}` - one campaign (also visible to its recipients)
- `POST /api/v1/gifts/campaigns/{id}/cancel` - cancel (COMPANY_ADMIN, SUPER_ADMIN)
- `GET /api/v1/gifts/suppliers` - the company's suppliers, for the picker
- `POST /api/v1/gifts/campaigns/{id}/quotes` - quote (OFFICE_PROVIDER or administrators)
- `POST /api/v1/gifts/campaigns/{id}/quotes/{quoteId}/approve` and `/decline` (COMPANY_ADMIN, SUPER_ADMIN)
- `POST /api/v1/gifts/campaigns/{id}/receive` - goods arrived (OFFICE_PROVIDER or administrators)
- `POST /api/v1/gifts/campaigns/{id}/handouts` and `.../handouts/{employeeId}/undo`
- `GET /api/v1/gifts/campaigns/{id}/recipients` - who got what
- `GET /api/v1/gifts/mine` - any employee: the gifts they are entitled to

## What is deliberately not here

No occasions catalogue, no comparison between suppliers, no partial delivery from more than one supplier, no per-person
customisation, and no automatic supplier ordering. A campaign is one supplier and one delivery date.

## Verifying it

Run against PostgreSQL 16 over HTTP: create (and re-create with the same idempotency key), quote, approve, the settlement visible
to finance, receive, eight hand-outs completing the campaign, undo, cancel voiding the settlement, the reminder job, and the
refusals (an office boy cannot approve, an employee cannot list campaigns, a stale quote cannot be approved twice, a past
delivery date is refused).
