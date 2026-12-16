# Finance Payables Capability Design

**Status:** Proposed architecture baseline for implementation
**Owner:** `andalus-ai/numou-finance`
**First consumer:** Commerce Affiliate commissions
**Related modules:** `accounting/numou-accounting-payables`, Accounting Receivables, Accounting domain/application, Billing, Payment, Wallet, Treasury

## 1. Decision

Do not create a second top-level Payables engine or a separate Affiliate Finance module.

Extend the existing `numou-accounting-payables` capability into the authoritative Finance Accounts Payable (AP) boundary. Preserve its existing vendor-invoice and procurement-matching behavior, while introducing source-neutral payable-obligation contracts for liabilities originating in Affiliate, Marketplace, Procurement, Workforce, Logistics, Construction and other capabilities.

The existing artifact coordinate remains stable during this evolution. The current `accounting/payables` location is retained for compatibility; its public contract must be usable by non-procurement sources.

## 2. Ownership

### Finance / Accounts Payable owns

- Validation and registration of financial payable obligations.
- Payee-level payable balances and open-item lifecycle.
- Due dates, payment terms, holds, disputes, approvals and payable adjustments.
- Partial settlement and allocation of disbursements to open obligations.
- Payable aging and outstanding-liability queries.
- Accounting posting/reversal requests through Accounting contracts.
- Payment and Wallet orchestration through their public application contracts.
- Reconciliation between payable allocations and confirmed financial movements.

### Source capabilities own

- The business facts and eligibility that create an obligation.
- Calculation policy and evidence for source-specific amounts (e.g. Affiliate commission plan, attribution and commission calculation).
- Source approval that the earning/contractual condition has been met.
- Source-specific dispute evidence and partner-facing experiences.
- Their own source aggregate and outbox; they do not write Finance tables.

### Explicit non-ownership

- Payables does not own vendor, affiliate, seller, contractor or employee identity master data.
- Payables does not own bank account credentials or payment-provider secrets.
- Payables does not implement a second ledger, Payment engine, Wallet balance, Money type, billing invoice engine or procurement lifecycle.
- Payables does not infer source eligibility from an order, delivery or attribution database.

## 3. Conceptual model

Use a generic obligation with opaque references, not an Affiliate-specific or Marketplace-specific aggregate.

### PayableObligation

Minimum semantic fields:

| Field | Meaning |
| --- | --- |
| `id` | Finance-owned obligation ID |
| `tenantId` | Trusted tenant scope |
| `payeeRef` | Opaque reference to the canonical party/payee |
| `sourceCapability` | Stable capability identifier, e.g. `commerce.affiliate` |
| `sourceType` / `sourceId` | Source aggregate type and ID |
| `sourceRevision` | Revision/version of the source fact |
| `sourceEventId` | Originating event ID |
| `description` | Human-readable reason, not identity |
| `amount` / `currency` | Exact amount using shared Foundation Money semantics |
| `dueAt` | Contractual due date |
| `termsRef` | Optional reference to effective-dated payment terms |
| `status` | AP obligation lifecycle |
| `idempotencyKey` | Durable source-command deduplication key |
| `createdAt` / `updatedAt` | Audit timestamps |
| `createdBy` | Actor/service identity from trusted context |
| `correlationId` / `causationId` | Distributed trace and causal lineage |

Persist source evidence as a versioned reference or immutable, bounded snapshot where required for audit. Do not persist foreign aggregate objects or assume the source database is queryable.

### Payable lifecycle

Recommended initial state model:

- `PENDING_VALIDATION`
- `OPEN`
- `ON_HOLD`
- `DISPUTED`
- `PARTIALLY_SETTLED`
- `SETTLED`
- `VOIDED`
- `WRITTEN_OFF`

Approval should be an explicit command/decision with actor, policy and audit evidence. If approval is required before an obligation becomes open, represent it as a separate approval decision or a clear transition; do not overload payment status.

### Keep financial lifecycles separate

1. **Obligation lifecycle:** whether the liability exists and how much remains payable.
2. **Accounting posting lifecycle:** whether the liability has been journal-posted, reversed or adjusted.
3. **Disbursement lifecycle:** whether Payment/Wallet has initiated, confirmed, returned or failed a transfer.
4. **Allocation lifecycle:** how confirmed disbursements are applied to one or more obligations.

A successful provider transfer is not proof of a payable allocation or journal posting. A journal posting is not proof of payment.

## 4. Public application contracts

The exact Java API should follow the existing Finance package and versioning conventions. The initial use cases should be:

- `RegisterPayableObligation`: validate tenant, source identity, payee reference, currency, amount and idempotency; create or return the existing obligation on replay.
- `ApprovePayableObligation`: apply configured authorization and maker-checker rules.
- `PlacePayableOnHold` / `ReleasePayableHold`: record actor, reason and policy evidence.
- `DisputePayableObligation` / `ResolvePayableDispute`: preserve dispute history; do not erase the original earning.
- `AdjustPayableObligation`: create a linked adjustment, never silently mutate a posted amount.
- `SchedulePayableSettlement`: create a disbursement request through Payment/Wallet contracts.
- `AllocateDisbursement`: allocate confirmed movement to one or more open obligations, supporting partial settlement.
- `GetPayableObligation` / `ListPayables`: tenant-qualified queries with authorization and pagination.
- `GetPayableAging`: due-date buckets derived from open balances.

Commands must carry tenant, actor, source reference/revision, source event, idempotency, correlation and causation metadata as applicable. Tenant ID is context, not authorization.

## 5. Integration ports

Keep domain and application modules infrastructure-neutral. Adapters implement ports for:

- Payable repository (tenant-qualified; optimistic concurrency/version checks).
- Source-reference validation (optional policy-specific validation without importing source entities).
- Authorization/policy evaluation.
- Accounting posting and reversal.
- Payment/Wallet disbursement submission and authoritative status lookup.
- Transactional outbox/inbox and event publication.

Finance must not directly call Affiliate internals or import Commerce domain packages. Distributed consumers use versioned API/event contracts; modular-monolith consumers use public application ports.

### Idempotency and ambiguous outcomes

- Enforce a unique key scoped by tenant and source capability.
- A repeated registration with the same key and same semantic payload returns the original obligation.
- Reuse of the same key with a different payload is a conflict, not an update.
- Before retrying an ambiguous Payment/Wallet timeout, query by the original idempotency key.
- Persist provider references and reconciliation status; never assume timeout means failure.
- Commit financial state changes and outbox records atomically.

## 6. Accounting integration

Payables owns the open-item liability subledger and its lifecycle; Accounting owns the general ledger and journal integrity.

Posting should use semantic account roles or a configured posting policy, not chart-of-account IDs supplied by Commerce. The posting adapter resolves tenant/company/ledger mappings and creates balanced journal entries. Posted journals are immutable; corrections use linked reversals/adjustments.

The AP balance and GL control account must be reconcilable. Do not count a payable twice by both treating the source commission entry and the Finance payable as independent liabilities.

## 7. Affiliate integration example

1. Commerce Affiliate calculates and approves a commission using its versioned plan and attribution evidence.
2. Affiliate emits an outbox event such as `CommissionApproved.v1` with tenant, partner reference, commission ID, amount, currency, plan version, source reference and idempotency key.
3. Finance consumes the event and registers one generic payable obligation with `sourceCapability=commerce.affiliate`.
4. Finance posts the liability through Accounting according to configured policy.
5. Finance schedules and executes disbursement through Payment/Wallet; it allocates only confirmed movements.
6. Finance publishes `PayableSettled.v1` (or partial/held/returned status events) for Affiliate's partner-facing history.
7. Commerce updates its projection; it does not mirror or own Finance's payable balance.

Marketplace seller settlements and other partner payments use the same contract with different source capability identifiers.

## 8. Relationship to existing modules

| Existing module | Relationship |
| --- | --- |
| `numou-accounting-payables` | Extend this existing capability; preserve vendor invoice and matching behavior |
| `numou-accounting-domain` | Reuse ledger/accounting contracts; do not put AP lifecycle entities in the shared ledger domain |
| `numou-accounting-application` | Reuse public journal posting application contracts |
| `numou-accounting-receivables` | Keep separate AR lifecycle; share neutral allocation patterns only where justified |
| `numou-billing-domain` | Billing creates receivables/invoices; do not make Billing the owner of supplier/partner payables |
| `numou-payment-*` | Execute and track transfers; no payable balance ownership |
| `numou-wallet-*` | Own wallet balances/movements; no AP invoice or source eligibility ownership |
| Treasury | Reuse existing payment-batch/netting/forecast seams after audit; do not add another generic settlement batch prematurely |

## 9. Implementation phases and acceptance

### P1 — Contract and domain foundation

- Add source-neutral payee and source references.
- Add payable obligation aggregate, repository port, application commands/queries and lifecycle tests.
- Preserve existing vendor invoice APIs and tests.
- Add tenant-scoped uniqueness, optimistic concurrency and replay/conflict tests.

### P2 — Accounting posting

- Add semantic posting request/receipt contracts.
- Integrate through the existing Accounting application boundary.
- Test balanced posting, reversal, idempotency and outbox atomicity.

### P3 — Disbursement and allocation

- Integrate existing Payment/Wallet public contracts.
- Support partial settlement, returned transfers, ambiguous timeouts and reconciliation.
- Keep approval/maker-checker and authorization at application boundaries.

### P4 — Affiliate adapter

- Map `CommissionApproved` to generic payable registration.
- Remove Affiliate-owned payout execution and settlement batch orchestration only after Finance behavior is verified.
- Preserve Affiliate commission calculation, attribution and partner-facing projections.

### P5 — Marketplace and other consumers

- Reuse the same public contracts for seller, contractor and supplier obligations.
- Do not add source-specific Finance modules unless a distinct financial invariant genuinely requires one.

### Required verification

- Tenant isolation and authorization.
- Idempotent create/replay and idempotency-key payload conflict.
- Concurrent updates and optimistic locking.
- Partial allocations and no over-allocation.
- Duplicate/out-of-order events and inbox replay.
- Payment timeout followed by authoritative lookup.
- Returned/failed transfers and reconciliation.
- Journal balance, reversal and AP-to-GL reconciliation.
- Clean root Maven reactor build, tests, reactor/BOM audit and consumer contract tests.

Do not claim production readiness until persistence migrations, transactional outbox/inbox adapters, authorization integration, payment/ledger adapters and clean-build evidence are present.
