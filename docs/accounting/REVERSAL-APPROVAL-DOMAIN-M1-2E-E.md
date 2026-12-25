# M1.2e-e — Finance-owned reversal approval lifecycle

## Scope

This milestone adds only the Finance domain model for a reversal approval request. It does not enable the REST reversal endpoint, authenticate principals, make Security decisions, persist approval records, or consume approval during journal posting.

## Domain contract

`ReversalApproval` binds an immutable business request to:

- tenant and ledger;
- original journal ID and its stable fingerprint;
- explicit reversal accounting date and reason;
- verified requester principal identifier (opaque to Finance);
- policy version snapshot;
- request and expiry timestamps.

The lifecycle is:

`REQUESTED -> APPROVED -> CONSUMED`

Terminal alternatives are `REJECTED`, `CANCELLED`, and `EXPIRED`.

Rules encoded by the aggregate:

- requester and approver must be different stable principal IDs;
- only a pending request can be approved, rejected or cancelled;
- only the requester can cancel a pending request;
- approvals and consumption must occur strictly before expiry;
- rejected/cancelled/expired/consumed requests cannot be reused;
- consumption must reference the same original-journal fingerprint captured at request time;
- an approval can be consumed only once and records the canonical reversal journal ID;
- expiry records its own timestamp and does not overwrite the original approval decision timestamp;
- reconstitution validates persisted lifecycle invariants and rejects inconsistent state.

## Boundaries

- The aggregate does not authenticate a principal. Only the adapter may obtain the opaque principal ID from Security's verified-principal context.
- The aggregate does not authorize request/approve/reject/override operations. Those decisions must be made through Security's published SPI and Finance policy.
- This aggregate is not a generic workflow engine. It models only the accounting-specific reversal approval invariant.
- No caller-supplied `reversedBy` or `approvedBy` string is accepted as proof of identity.
- Approval consumption must later be added to the existing PostgreSQL journal reversal unit of work, in the same transaction as journal, balances, idempotency and outbox.

## Verification boundary

Domain unit tests cover separation of duties, fingerprint binding, single-use consumption, cancellation ownership, terminal rejection, expiry and reconstitution validation.

The following remain intentionally outside this slice: persistence/migration, scoped repository, Security adapter composition, approval audit outbox, transaction-level approval consumption, concurrency and REST enablement. The endpoint stays disabled until those are implemented and verified.
