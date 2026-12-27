# Reversal approval application flow — M1.2e-h

## Scope

This milestone introduces the Finance application orchestration for a durable full-reversal approval lifecycle:

1. Request an approval for one posted original journal and immutable reversal meaning.
2. Approve the request with a distinct, verified checker.
3. Execute only the approved request through the approval-bound journal posting unit of work.

The REST journal routes remain disabled. This is an application/CQRS path, not a public endpoint enablement.

## Application boundaries

- Commands contain tenant, ledger, journal/approval identity, business reason/date, expected version and idempotency key. They do not contain requester, approver or executor identity.
- ReversalAuthorizationPort is a narrow Finance-owned authorization boundary. Its adapter must derive a stable principal from the verified Numou Security context and authorize the concrete tenant/ledger/journal action.
- ReversalApprovalPolicyPort supplies a versioned Finance policy snapshot and bounded approval TTL. The client cannot choose a policy version or expiry.
- Both adapter implementations currently fail closed. No caller-supplied actor string or implicit allow policy is accepted.
- ReversalApprovalApplicationService owns request/approve/execute orchestration. ReversalApprovalRepository owns durable approval lifecycle snapshots and append-only audit events.
- JournalPostingUnitOfWork remains the only financial transaction boundary. Execution passes the persisted approval ID/version and verified approver identity; the adapter revalidates and consumes the approval with journal, balances, idempotency and outbox.

## Fingerprints and idempotency

JournalEntryFingerprint is the shared domain-level canonical fingerprint implementation. Original-journal fingerprints bind normalized journal meaning; reversal fingerprints additionally bind the original journal, accounting date and reversing principal. Generated reversal IDs and persistence timestamps are excluded.

Approval request fingerprints bind tenant, ledger, original journal ID/fingerprint, accounting date, reason, requester principal and policy version. They deliberately exclude generated approval IDs and request/expiry timestamps so exact retries resolve to the canonical approval request.

## Legacy path

The old ReverseJournalEntryCommand is deprecated and is no longer registered in the command bus. JournalEntryReversalService fails closed. New callers must use RequestReversalApprovalCommand, ApproveReversalApprovalCommand and ExecuteApprovedReversalCommand.

## Security and rollout

The authorization and policy adapters intentionally deny by default until the published Security SPI is version-aligned and the Finance policy adapter is implemented. Do not replace them with caller-supplied actor strings, default-allow logic or a temporary unverified identity provider. The public journal/reversal REST routes remain disabled.

## Verification

Application tests cover request replay, maker-checker approval, approval-bound execution, and authorization denial before journal reads. PostgreSQL Testcontainers tests in M1.2e-g cover the atomic transaction, competing executions and rollback. Full Finance CI is required before this milestone is considered verified.
