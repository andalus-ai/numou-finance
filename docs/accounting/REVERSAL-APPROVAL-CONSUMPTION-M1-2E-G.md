# Atomic reversal approval consumption — M1.2e-g

## Scope

This milestone adds an approval-bound journal posting unit-of-work reverse contract and a PostgreSQL implementation that consumes the durable ReversalApproval in the same transaction as the financial reversal.

## Transaction invariants

The approval-backed path:

1. Requires a posted original snapshot, a posted reversal linked to that original, a scoped approval ID, expected approval version, verified approver principal ID, idempotency key and canonical reversal fingerprint.
2. Reserves the tenant/ledger-scoped journal-reversal idempotency identity. Exact replay is accepted only when the same approval is already CONSUMED by the canonical reversal ID.
3. Locks and reloads the original journal in tenant/ledger scope; it must still be POSTED and its fingerprint must match the approval and caller snapshot.
4. Locks the approval row in the same tenant/ledger scope and verifies APPROVED state, expected version, original journal binding, approved accounting date, non-expiry, requester/approver separation and equality between the verified principal and persisted approver.
5. Requires an existing OPEN fiscal period, locks affected accounts deterministically, and writes balances, reversal journal and outbox events.
6. Changes the approval snapshot to CONSUMED, links the canonical reversal ID, increments the version and appends the CONSUMED lifecycle event.
7. Commits all writes together. Any failure rolls back the approval consumption, idempotency reservation, journal, balances and outbox.

## Security boundary

The application caller must pass an opaque principal ID obtained from a verified server-side Security context. A command-supplied string is not authentication. The adapter verifies that this identity matches the principal persisted on the approval decision, but does not replace the platform authorization service or decide whether the approver was eligible under policy.

Public reversal and approval routes remain disabled until the Finance application flow is wired to verified Security context and policy authorization. Legacy reversal overloads remain deprecated for source compatibility during caller migration; new application flows must use only the approval-bound overload and legacy call sites must be removed before production enablement.

## Domain boundary correction

The CI-blocking dependency inversion was corrected in this milestone: ShariaContractType is a shared accounting-domain classification used by the journal aggregate and Islamic-finance capability. Its source now belongs to numou-accounting-domain under the existing package name; the optional Islamic capability consumes the domain type instead of owning a type required by the core aggregate.

## Verification

PostgreSQL Testcontainers coverage exercises successful consumption, exact replay without duplicate outbox publication, wrong principal, stale approval version, unknown scoped approval, concurrent competing reversals, and rollback when outbox persistence fails. Additional follow-up coverage should exercise approval expiry and a changed original journal between request and consumption.
