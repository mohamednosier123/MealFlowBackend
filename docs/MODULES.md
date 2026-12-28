# Module ownership and extraction notes

| Module | Status | Owns (schema) | Public API (root package) | Depends on | Extraction |
|---|---|---|---|---|---|
| shared | done | none | TenantContext, exceptions (OPEN module) | none | stays shared |
| identity | **implemented** | `identity` | `IdentityApi` | shared | keep with core until auth is split out |
| company | **implemented** | `company` | `CompanyApi`, `EmployeeRegistered` | identity | stays in core |
| vendor | **implemented** | `vendor` | planned | company | later, own catalog service |
| pricing | **implemented** | `pricing` | planned | company | with cost allocation |
| costallocation | **implemented** | `costalloc` | planned | pricing | with pricing |
| ordering | **implemented** | `ordering` | planned | vendor, pricing, costallocation, company | stays in core |
| payment | **implemented** | `payment` | planned | costallocation | last: ledger consistency; needs outbox |
| buffet | **implemented** | `buffet` | planned | company, pricing | optional |
| ai | **implemented** | none (calls facades) | planned | ordering, vendor, pricing | early: only talks via facades |
| notification | **implemented** | `notification` | planned | ordering, payment, company | first: event driven |
| reporting | **implemented** | `reporting` | planned | ordering, payment, company, vendor | second: read replica / projections |

Rules (enforced by `ArchitectureTests`): other modules use only the types in a module's root package; no cycles;
dependencies must be declared in `package-info.java`; domain packages contain no Spring or JPA types.

Flyway: one folder per module under `db/migration/<module>/`; version numbers are global, so reserve ranges
(for example identity V1, company V2, vendor V3, and so on) to avoid clashes.
