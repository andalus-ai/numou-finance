# PSAK publication transactional integration

The publication service composes the pure lifecycle policy, a permission port, and
one atomic persistence port. Registration inserts the immutable release, sequence-1
REGISTERED event, audit record, and outbox event in one database transaction.
Transitions lock the current lifecycle head, verify the expected sequence and state,
then append the next event plus audit and outbox records in the same transaction.
Any failure rolls back all writes.

The adapter reuses the existing V8 `accounting.audit_record` and V3
`accounting.outbox_event` tables; it does not introduce parallel audit/outbox
subsystems. Those schemas require tenant and ledger IDs although standards are
global reference data, so this integration reserves `system` / `reference-data`
as a platform scope. Consumers must explicitly route this scope and must never
interpret it as a customer tenant or ledger.

Authorization is a required application port. Its implementation must derive
principal and grants from authenticated server context, not request-body claims.
The policy validates lifecycle and separation of duties; the permission adapter
must enforce roles, scopes, and approval permissions.

Before production activation, add PostgreSQL Testcontainers coverage, wire a
concrete authorizer to the existing security/governance capability, and ensure
outbox consumers route the reserved global reference-data scope.
