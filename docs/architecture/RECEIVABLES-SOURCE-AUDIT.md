# Accounts Receivable Source Audit

**Milestone:** M1.3 — AR canonicalization  
**Status:** Source audit; no runtime behavior or schema changed  
**Baseline:** `main` at the time this audit was prepared

## Executive decision

Do not merge the two AR repository interfaces mechanically and do not delete either migration yet.

The current model has no tenant/company/ledger/fiscal-period scope, while V6 defines a scoped AR schema and V9 introduces a second, unscoped schema. The active PostgreSQL repositories use V9. A safe canonicalization must first restore the missing scope at the application/domain boundary, decide how existing V9 records are assigned to trusted accounting scopes, and make invoice/payment application atomic.

**Proposed canonical direction:**
- One AR invoice aggregate and one application-facing invoice repository port.
- One AR payment aggregate and one payment repository port.
- Tenant and accounting scope are mandatory command/query inputs resolved from verified request context, never accepted from client-supplied scope fields.
- V6's scoped table family is the intended target shape, subject to a reviewed migration/data-reconciliation plan.
- V9 is legacy persistence that must remain readable until its data is reconciled; no destructive drop or guessed tenant backfill.
- Payment receipt and application must be one idempotent unit of work when the API operation promises both.

## 1. Competing application/repository paths

### Invoice repository ports

Two interfaces represent the same `CustomerInvoice` aggregate:

- `domain.ar.CustomerInvoiceRepository`: `find(id)`, `save(invoice)`.
- `receivables.repository.InvoiceRepository`: `find(id)`, `save(invoice)` returning the aggregate.

Implementations:
- `InMemoryCustomerInvoiceRepository` implements the domain interface.
- `InMemoryInvoiceRepository` implements the receivables interface.
- `PostgresInvoiceRepository` implements the receivables interface and targets V9 tables.

Two services orchestrate the same lifecycle:
- `application.ar.ArInvoiceService` uses the domain repository.
- `receivables.application.InvoiceService` uses the receivables repository.

The REST resource injects both and chooses between them using null-based fallback. It also injects the concrete in-memory repository for reads. This is not a valid production composition boundary.

**Decision:** retain the Receivables capability as the owner of AR application behavior; remove the legacy `ArInvoiceService` path only after all callers and tests have migrated. Keep one repository port in the Receivables capability's application/domain boundary, with tenant-qualified methods.

## 2. Critical tenant and accounting-scope mismatch

### V6 schema

V6 creates:
- `ar_customer_invoice` with `tenant_id`, `company_id`, `ledger_id`, `period_id`.
- `ar_customer_invoice_line` linked to that invoice.
- `ar_customer_payment` with the same scope fields, optional invoice reference, cash account and AR account.

### V9 schema

V9 creates a second family:
- `ar_receivable_invoice` has no tenant, company, ledger or period columns.
- `ar_receivable_invoice_line` is linked only by invoice ID.
- `ar_receivable_payment` has no tenant or accounting-scope columns and no invoice/application reference.

### Active adapter behavior

- `PostgresInvoiceRepository` reads/writes `ar_receivable_invoice` and its lines.
- `PostgresPaymentRepository` reads/writes `ar_receivable_payment`.
- Neither repository receives verified tenant or accounting scope.
- Invoice and payment lookups use ID only.
- The current `CustomerInvoice` and `CustomerPayment` aggregates carry no tenant/company/ledger/period scope.

This is a cross-tenant data-isolation risk, not just duplicate schema. The old V6 schema is not safely usable by the current model without introducing mandatory scope through the application boundary.

**Decision:** tenant/scope must be required for every AR read and write. Resolve tenant from the verified host request context. Company, ledger and fiscal period must be authorized and resolved by trusted server-side policy/context, not accepted as trusted values from the request body. Repository queries and updates must include the complete scope.

## 3. Migration/data compatibility

V9 does not migrate V6 rows; it creates new tables. The two schema families can therefore diverge.

V9 records do not contain enough information to infer tenant, company, ledger or fiscal period. A migration must not populate those values with a default tenant or arbitrary ledger.

Required migration strategy:
1. Inventory production/staging row counts and references in both V6 and V9 table families.
2. Determine whether either family contains deployed data and whether identifiers overlap.
3. Obtain an authoritative mapping for every V9 invoice/payment to tenant, company, ledger and fiscal period.
4. Reconcile payment-to-invoice application and journal references.
5. Backfill into the canonical scoped tables with collision detection and a row-level reconciliation report.
6. Validate totals, outstanding balances, payment statuses and foreign-key relationships.
7. Only then schedule legacy-table retirement in a separate reviewed migration.

If V9 has no deployed data, document that evidence and migrate the application directly to the scoped schema. Do not assume an empty database from source code alone.

## 4. Payment lifecycle is not atomic or fully modelled

Current `PaymentService` flow:
1. `receive()` persists a pending payment.
2. `apply()` loads payment and invoice separately.
3. It mutates the invoice outstanding balance.
4. It marks the payment applied.
5. It saves invoice and payment using independent repository calls.

There is no shared transaction/unit-of-work boundary. A failure between saves can leave invoice and payment inconsistent. A retry may also encounter a pending/applied split.

Additional findings:
- `CustomerPayment` does not retain the target invoice/application reference.
- V9 payment schema does not retain invoice ID, cash account or AR account.
- V6 payment schema has invoice/account fields, but the current adapter does not use it.
- `PostgresPaymentRepository.save` upserts only payment status on conflict; it does not update or validate the immutable payment identity/amount/customer fields.
- `PaymentService.receive` checks existence before insert, which is race-prone without a unique/idempotency contract.
- Applying a payment uses the full payment amount; partial allocation and unapplied balances are not represented.
- Payment lifecycle has `PENDING/APPLIED/REVERSED`, but the invoice aggregate separately adjusts outstanding balance. Reversal/void semantics need an explicit compensating allocation model.

**Decision:** separate payment receipt from allocation as explicit lifecycle operations. A receipt is durable and idempotent; allocation is a distinct, scoped, transactional operation with a unique allocation ID and immutable amount/currency/customer references. If the existing endpoint is intentionally receive-and-apply, both steps and posting/outbox effects must commit atomically.

## 5. Domain and API gaps

- `CustomerInvoice` tracks status and outstanding balance, but has no tenant/accounting scope.
- `CustomerPayment` has no tenant/accounting scope or persisted application relationship.
- `CustomerId` is string-backed and explicitly represents an externally owned customer identity; preserve this as a reference, do not create an Accounting-owned customer aggregate.
- Invoice registration DTO has no trusted tenant/accounting scope; that is correct for client trust, but server-side request context is not currently injected into the AR service path.
- Resource-level null-based service selection hides configuration errors and can route reads and writes to different stores.
- The REST resource wraps synchronous JDBC/service work in `Uni.createFrom().item`; this does not make blocking JDBC non-blocking. Execution model should be addressed when the AR endpoint is hardened.

## 6. Missing verification

No AR PostgreSQL Testcontainers repository tests were found in the adapter test tree. Existing AR tests are domain/service tests and a REST resource test wired manually to the in-memory repository.

Required coverage before production enablement:
- Tenant isolation for invoice and payment find/save/list operations.
- Company/ledger/period scope isolation.
- Header/line atomic persistence and rollback.
- Invoice lifecycle reconstitution without event replay.
- Payment receipt idempotency under concurrent duplicate requests.
- Allocation atomicity across invoice balance, allocation record, payment state and journal/outbox records.
- Concurrent allocation against the same invoice cannot over-apply the balance.
- Partial allocation and unapplied balance behavior.
- Payment reversal/void compensates allocations and ledger effects; it must not rewrite historical facts.
- Migration reconciliation checks and duplicate-ID detection.
- REST composition test proves only one AR service/repository path is wired.

## 7. Recommended implementation sequence

### M1.3a — contract and scope
- Define an immutable AR accounting scope value (tenant, company, ledger, fiscal period) using existing shared tenant/ledger/period types where available.
- Add verified context/authorization ports to AR use cases.
- Tenant-qualify repository contracts and remove ID-only production access.
- Define one canonical invoice service and one canonical repository port.

### M1.3b — canonical scoped persistence
- Add/adjust PostgreSQL adapter against the scoped schema.
- Make invoice header and lines transactional.
- Add scoped payment receipt persistence.
- Keep V9 data intact until the migration decision and reconciliation are complete.

### M1.3c — allocation and posting consistency
- Introduce payment allocation aggregate/record and idempotency key.
- Add transaction/unit-of-work port shared by invoice, payment, journal and outbox adapters.
- Commit allocation, outstanding balance, payment state and posting/outbox records atomically.
- Define partial allocation and reversal behavior explicitly.

### M1.3d — cutover
- Replace null-based REST fallback with one injected application service.
- Remove the legacy in-memory CDI producer.
- Retire old application service and V9 tables only after caller inventory, data reconciliation and compatibility tests.
- Add architecture tests that prohibit unscoped AR repository access.

## 8. Scope guardrails

- Do not introduce a second Money type; use the Foundation Money/currency primitives where their precision and API fit the AR contract.
- Do not make Accounting own Customer identity; keep CustomerId as an external party reference.
- Do not trust tenant/company/ledger/period supplied by HTTP clients.
- Do not silently assign tenant or accounting scope to legacy V9 records.
- Do not claim payment atomicity until one database transaction covers all relevant writes.
- Do not remove V6 or V9 migrations merely to make the source tree look clean.
