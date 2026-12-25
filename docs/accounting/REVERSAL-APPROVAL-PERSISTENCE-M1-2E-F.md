# Reversal approval durable persistence — M1.2e-f

## Scope

This milestone adds durable Finance-owned persistence for the existing `ReversalApproval` aggregate. It does not add a REST endpoint, authenticate principals, authorize approvers, or enable reversal execution.

## Storage model

- `reversal_approval` stores the current aggregate state, immutable request binding, request idempotency key/fingerprint and optimistic-lock version.
- The primary key and all lookup/update predicates include tenant and ledger.
- The original journal and optional consumed reversal references are composite foreign keys within the same tenant and ledger.
- `reversal_approval_event` stores one append-only row per lifecycle transition. Its sequence equals the aggregate version: request is version 0, each transition increments by one.
- A database trigger rejects update/delete of approval event rows.
- Request replay with the same scoped key and fingerprint returns the original approval ID. A different fingerprint is rejected.
- State updates lock the scoped row, compare the expected version, update the snapshot and append the event in one PostgreSQL transaction.

## Security and transaction boundary

The repository is persistence, not an authorization boundary. The actor passed to `update` must come from a verified Security principal context. Caller-supplied usernames, display names, `approvedBy`, or `reversedBy` values are not identity proof.

The generic `update` operation must not be used to consume approval independently. A later milestone must add approval consumption to `JournalPostingUnitOfWork.reverse` so the approval state, reversal journal, account balances, reversal idempotency and outbox event commit or roll back together. The original journal fingerprint must be revalidated under the same transaction and lock.

The existing accounting workflow `ApprovalNode` describes workflow graph configuration and approver modes; it is not a durable approval-instance repository and does not replace this aggregate.

## Explicit exclusions

- No Security SPI dependency is added while its publishable version is unconfirmed.
- No public reversal or approval REST routes are enabled.
- No independent workflow engine or generic cross-capability approval abstraction is introduced.
- No claim is made that approval consumption and journal reversal are atomic in this milestone.

## Verification

Testcontainers coverage exercises migration, scoped lookup, idempotent request replay, conflicting request fingerprints, optimistic version checks and append-only event protection. Full Finance reactor CI remains the final verification gate.
