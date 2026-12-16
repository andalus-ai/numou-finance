# Accounts Payable

This module is the authoritative Finance capability for payable obligations and supplier invoices.

## Ownership

- Finance owns the payable open item, approval state, due date, holds, disputes, adjustments and eventual settlement allocation.
- Source capabilities (Affiliate, Marketplace, Procurement, Workforce, Logistics, etc.) own their eligibility and business facts. They submit opaque source references; they do not write Finance persistence.
- Payee master data and bank credentials remain owned by identity/party and payment-provider capabilities.
- Payment and Wallet execute movement; Accounting owns journal posting. This module coordinates with those capabilities through application ports added in later milestones.

## Domain foundation

`PayableObligation` is the source-neutral open-item aggregate. `PayeeReference` and `PayableSourceReference` are opaque, versioned references and deliberately contain no Commerce or other source-domain types. `PayableScope` scopes the obligation to tenant, company, ledger and period.

The amount is currently represented as the existing module convention of `BigDecimal` plus ISO 4217 currency code. Do not introduce a second Money type. The application/adapter integration must map this representation to the canonical shared Foundation Money contract once its exact public API is wired into this module.

## Lifecycle

- Registration starts at `PENDING_APPROVAL`.
- Approval opens the obligation.
- Holds and disputes are explicit states with controlled release/resolution.
- Adjustments are immutable, uniquely identified, same-currency entries and cannot make the obligation negative.
- Void operations retain their reason.
- `PARTIALLY_SETTLED`, `SETTLED` and `WRITTEN_OFF` are reserved lifecycle states; allocation and write-off behavior belongs to subsequent milestones, not direct status mutation.

## Follow-up milestones

1. Repository/application ports: tenant-scoped uniqueness, durable idempotency, optimistic concurrency and authorization.
2. Accounting posting: balanced accrual, reversal and AP-to-GL reconciliation.
3. Disbursement: payment/wallet orchestration, partial allocations and ambiguous-timeout lookup.
4. Source adapters: Affiliate first, then Marketplace and other source capabilities.

Vendor invoice and procurement matching behavior remain supported and are not replaced by this generic aggregate.
