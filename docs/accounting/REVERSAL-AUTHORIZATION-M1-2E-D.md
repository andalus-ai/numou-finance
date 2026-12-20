# M1.2e-d — Reversal authorization and maker-checker design gate

## Decision

Do not add a caller-controlled `approvedBy` or `reversedBy` field as an authorization mechanism. Reversal authorization must be based on a verified principal and a policy decision, not an identity string supplied by a command.

A full reversal is a high-impact accounting mutation. The default policy is maker-checker: the requester and approver must be different principals. The approval must be bound to the exact reversal request and consumed atomically with the reversal journal, balance effects, idempotency result and outbox records.

This milestone is a source-backed design gate. It intentionally does not add a second approval engine or invent new Security APIs; the current Security SPI types were audited in numou-security main.

## Current source findings (main)

### 1. Existing journal approval is not sufficient for reversal authorization

`ApproveJournalEntryCommand` currently contains only `journalEntryId` and a caller-supplied `approvedBy` string.

`ApproveJournalEntryHandler`:
- loads by unscoped `findById(journalEntryId)`;
- trusts `approvedBy` from the command;
- invokes `JournalEntry.approve(...)`;
- saves outbox events separately from saving the journal;
- does not compare the approver with the maker/submitting principal;
- does not obtain or enforce a Security authorization decision.

`JournalEntry.approve(checker)` currently accepts both `PENDING_APPROVAL` and `DRAFT`, and does not enforce separation of duties. Therefore the existing approval lifecycle must not be treated as a secure maker-checker control.

### 2. The current reversal application service does not enforce an authorization policy

`JournalEntryReversalService.reverse(...)` validates the scoped journal lookup and delegates persistence to `JournalPostingUnitOfWork.reverse(...)`, but:
- `reversedBy` is a caller-provided string;
- there is no verified-principal port or authorization policy port in the service;
- there is no approval request, approval evidence or maker-checker check;
- a valid reversal idempotency key is not proof of permission.

The PostgreSQL unit of work provides the financial transaction boundary. It must remain the owner of atomic financial persistence, not become an alternate policy engine.

### 3. Do not duplicate Numou Security in Finance

The existing `LEDGER-AUTHORIZATION-INTEGRATION-READINESS-AUDIT.md` records that the Finance adapter must consume published Security SPIs and must not parse tokens, reconstruct principals from actor strings, or copy Security implementation classes.

The same boundary applies to reversal commands:
- Security authenticates the principal and supplies trusted identity/tenant context.
- Finance owns reversal business policy, approval lifecycle and financial invariants.
- The Finance adapter composes the Security authorization port with the Finance application ports.
- The command's actor string is never authoritative.

## Target authorization model

### Request and approval lifecycle

Use a Finance-owned reversal approval aggregate (or extend a proven existing Finance approval capability only after a source-level duplication audit). The lifecycle is:

`REQUESTED -> APPROVED -> CONSUMED`

Terminal alternatives:
- `REJECTED`
- `CANCELLED`
- `EXPIRED`

Rules:
- A request is immutable with respect to its financial meaning after submission.
- Editing the accounting date, original journal, reason, scope or reversal semantics creates a new request and invalidates the previous approval.
- An approval is single-use and cannot authorize another reversal.
- An approval cannot be consumed after expiry, cancellation or rejection.
- A rejected request cannot be resubmitted by mutating the old record; create a new request linked to the prior decision for traceability.
- A retry of the same approved reversal returns the canonical reversal ID through durable idempotency; it does not consume the approval twice or reapply balances.

### Request identity and fingerprint binding

The approval request must bind at least:
- tenant and ledger;
- original journal ID and stable original-journal fingerprint/revision;
- explicit reversal accounting date;
- full-reversal operation type;
- requester principal ID;
- reason;
- policy version and approval requirement snapshot;
- request ID and creation/expiry timestamps.

The approval fingerprint must cover the exact business semantics. It must not depend on generated reversal journal IDs, event timestamps or other retry-variant values.

The consuming transaction must revalidate that:
1. the original journal is still POSTED and still matches the approved fingerprint;
2. the approval is APPROVED, unexpired and unconsumed;
3. the approval tenant/ledger/original/date/request fingerprint matches the reversal;
4. the approver is eligible under the policy and differs from the requester;
5. the approval has not been revoked or superseded.

### Maker-checker policy

Default:
- requester cannot approve their own reversal;
- approver must have a verified Security authorization decision for the reversal-approval action in the same tenant and ledger scope;
- requester and approver are stable principal identifiers, not display names or free-form usernames.

Policy may support:
- amount/risk thresholds that require one or more independent approvers;
- optional multi-party approval for high-risk or regulated tenants;
- policy versioning and effective dates;
- configurable limits, but never a configuration that silently disables mandatory separation of duties for a protected deployment.

Do not infer amount thresholds from one journal line. Use the journal's normalized total debit (equal to total credit) in the ledger currency and preserve any base-currency valuation/policy semantics explicitly.

### Privileged override

An override is not a hidden bypass. If a tenant's policy permits emergency override:
- require a distinct permission/action such as `accounting.journal.reversal.override`;
- require a non-empty structured override reason and incident/reference ID;
- capture the verified override principal, policy version and timestamp;
- record both the failed/waived approval requirement and the override decision;
- make the override visible in audit queries and emitted events;
- prohibit an override from bypassing tenant/ledger scope, fiscal-period checks, journal immutability, idempotency or the one-full-reversal constraint.

The default policy is no override unless explicitly enabled by an authorized policy configuration.

## Application and adapter boundaries

### Application ports

The application layer should depend on narrow ports, not Security adapter classes:

- Security already exposes `CurrentPrincipalContextPort`, returning `VerifiedPrincipalContext` with typed `Principal` and verified Foundation `TenantId`. Finance must consume it from the adapter boundary; do not introduce a duplicate `CurrentPrincipalPort`.
- Security already exposes `AuthorizationServicePort.authorize(AccessRequest)`, `ResourceAuthorizationPort`, and the `AccessDecision` allow/deny result. The concrete ledger resource ID must be supplied so the current Security authorization service requires resource-level evaluation and denies when the evaluator is absent.
- Finance should define a narrow application-owned `ReversalAuthorizationPort` only if the application needs to abstract the Security decision from its adapter. The adapter implements it by composing the actual Security SPI; do not make the Accounting domain/application depend directly on Security adapter classes.
- `ReversalApprovalRepository`: tenant/ledger-scoped request/decision access for the Finance-owned approval lifecycle.
- Existing `JournalPostingUnitOfWork`: remains the single financial transaction boundary.

The Security SPI exists in source but its artifacts are still `0.1.0-SNAPSHOT` and Finance does not yet consume them. Do not add an unresolved dependency before publication/version alignment. Until then, keep the protected reversal endpoint disabled/fail-closed and never accept a caller-supplied actor string as a substitute.

### Transactional consumption

Extend the existing reversal transaction contract rather than introducing a parallel financial transaction manager.

The PostgreSQL adapter must, in one transaction:
1. reserve/replay the reversal idempotency identity;
2. lock and revalidate the original journal;
3. lock the approval record and verify its scope, state, expiry and request fingerprint;
4. recheck the approval's single-use status;
5. lock the correction fiscal period;
6. lock accounts in deterministic order;
7. persist the reversal journal and account effects;
8. mark the approval consumed with the canonical reversal ID;
9. persist the versioned reversal and approval-consumed audit outbox events;
10. commit.

Any failure rolls back all changes, including approval consumption. Do not mark an approval consumed before the journal transaction commits. A replay of an already successful reversal must return the stored reversal ID without needing to consume a second approval.

Lock order must be documented and tested against period close, approval/revocation and competing reversal requests. Avoid a transaction that locks approval then waits for original while another path locks original then approval.

### Audit evidence

Approval and override evidence must be append-only and attributable. Capture:
- request and decision IDs;
- verified requester and approver principal IDs;
- tenant, ledger and original journal IDs;
- approved request fingerprint and policy version;
- decision (approve/reject/override/consume);
- reason and optional incident reference;
- occurred-at timestamp;
- correlation and causation IDs;
- canonical reversal ID when consumed.

Do not store bearer tokens, raw JWTs, secrets or unnecessary personal data.

Publish through the transactional outbox. Do not write the audit record in a separate best-effort transaction after posting. Audit read models may be rebuilt from durable evidence.

## Compatibility and migration

- Do not reinterpret legacy `APPROVED` journal states as proof that a reversal has been authorized.
- Do not infer historical requester/approver separation from the `createdBy`/`approvedBy` strings.
- Existing reversals without approval evidence remain historical facts; do not fabricate approvals during migration.
- New protected reversals must require the new authorization flow once enabled.
- Define an explicit deployment rollout mode: protected mode fails closed if principal/authorization/approval adapters are absent. A temporary legacy mode, if needed for migration, must be explicit, time-bounded, observable and unavailable by default in production.

## Acceptance tests

### Identity and authorization
- Missing verified principal or tenant denies before journal/approval reads.
- Caller-supplied `reversedBy` cannot impersonate another principal.
- Missing authorization adapter or policy decision denies; no permissive fallback.
- Requester cannot approve own reversal.
- Approver without tenant/ledger-scoped permission is denied.
- Cross-tenant and cross-ledger approval IDs cannot be used.

### Approval binding and lifecycle
- Approval for a different original, ledger, date, reason or fingerprint is rejected.
- Expired, rejected, cancelled, revoked or already-consumed approval is rejected.
- Concurrent consumption attempts produce one reversal and one consumed approval.
- Exact idempotent replay returns the same reversal ID without a second ledger movement or duplicate event.
- Same idempotency key with different semantics is rejected.
- Reversal request mutation invalidates prior approval.

### Financial atomicity and audit
- Outbox failure rolls back reversal journal, balances and approval consumption.
- Account/fiscal-period/original-journal lock failure leaves approval unconsumed.
- Closed/missing correction period prevents reversal even with an approved request.
- Original posted journal remains unchanged.
- Approval, override and consumption evidence are durable and replay-safe.
- Maker, checker, override actor, policy version, reason and correlation/causation can be audited.

## Delivery sequence

1. Publish/version-align the existing Security verified-principal and authorization SPI artifacts; confirm operation-specific reversal permission semantics (the current Security action vocabulary is generic and includes PERFORM).
2. Define Finance-owned reversal approval contracts and state machine in the accounting application/domain boundary.
3. Add scoped persistence and append-only audit/outbox schema in a forward-only migration.
4. Add authorization composition in the Finance adapter; fail closed when required Security ports are absent.
5. Extend the existing reversal unit of work to consume approval and persist audit evidence atomically.
6. Add application tests and PostgreSQL Testcontainers concurrency/rollback tests.
7. Enable protected runtime only after full Finance + Security integration verification.

## Explicit non-goals

- No duplicate generic workflow/approval engine inside Accounting.
- No Finance-owned user, group, role or token model.
- No authorization inferred from a tenant ID, ledger ID, group name or caller-supplied actor string.
- No separate database transaction for approval consumption or audit evidence.
- No direct changes to Security persistence from Finance.
- No weakening of the existing immutable reversal, fiscal-period, idempotency or tenant/ledger invariants.

## Verification status

Source audit and design contract only. No runtime behavior or schema is changed in this milestone. The next implementation slice must be based on the actual published Security SPI and must include application and PostgreSQL integration tests.
