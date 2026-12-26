# Accounting Maker-Checker Remediation Contract — M1.6b

**Status:** Source-level implementation contract; production posting policy is not yet enforced end-to-end.
**Baseline:** `main` at `d79d96c0a77869c46d5f0f01fd00089f5c885f52`.

## 1. Current source findings

The canonical posting route is:

`PostJournalEntryHandler.handle()` -> `JournalPostingService.post()` -> `JournalPostingUnitOfWork.commit()`.

The current service creates a new `JournalEntry` in `DRAFT`, validates it, then calls `entry.post(...)` directly before committing it. The aggregate currently permits `DRAFT -> POSTED` as well as `APPROVED -> POSTED`. Consequently, the canonical application path bypasses the approval lifecycle.

The approval path is not a safe substitute today:

- `ApproveJournalEntryHandler` uses the deprecated unscoped `JournalEntryRepository.findById(id)` API.
- It calls `entry.approve(command.approvedBy())` without verifying that the approver differs from the maker.
- It persists outbox and journal through separate repository calls rather than one transaction.
- `ApproveJournalEntryCommand.approvedBy` is caller-provided text; this handler does not resolve a trusted Security principal.
- `PostJournalEntryCommand.postedBy` is also caller-provided and is not proof of authenticated identity or authorization.

The existing `ApprovalMode` / `ApprovalNode` workflow types are not wired into the canonical journal-posting service as an authoritative policy decision. The durable `ReversalApproval` lifecycle is specific to full journal reversals and must not be repurposed as generic journal approval.

## 2. Required target behavior

1. A journal enters `DRAFT` and may be edited only while draft.
2. Submission moves it to `PENDING_APPROVAL` when policy requires maker-checker.
3. Approval must be a distinct authorized action by a different verified principal when segregation-of-duties applies.
4. Only `APPROVED` journals may transition to `POSTED` under maker-checker policy.
5. Straight-through posting is allowed only when a trusted, versioned policy decision explicitly classifies the journal as eligible and records the policy/version and authorization evidence.
6. The posting decision, journal transition, balance changes, durable idempotency and outbox must be committed atomically.
7. Tenant, company, ledger and fiscal-period scope must come from trusted server-side context and policy, not command-body identity fields.
8. A failed or missing Security/policy integration must fail closed; it must not silently default to straight-through posting.

## 3. Implementation sequence

### M1.6b.1 — Establish trusted policy and principal contracts

- Define an application port for a versioned posting-approval decision. It must distinguish `REQUIRES_APPROVAL` from `STRAIGHT_THROUGH_ALLOWED` and include a policy revision/reference.
- Define a trusted actor context supplied by the Security adapter; actor IDs must be opaque verified principal IDs, not command strings.
- Require a policy decision to include the reason/evidence reference and applicable tenant/ledger scope.
- Do not add a Finance-local role/permission registry or treat the existence of a workflow node as authorization.
- Until a production Security adapter exists, the runtime default must deny posting rather than allow an implicit bypass.

### M1.6b.2 — Make journal lifecycle authoritative

- Remove `DRAFT -> POSTED` from the aggregate's ordinary `post()` transition.
- Keep approval transition limited to `PENDING_APPROVAL -> APPROVED`; do not allow approving a draft directly.
- Enforce requester/maker != approver where policy requires separation of duties.
- Persist submission, approval and posting audit metadata from trusted principal context.
- Ensure reconstitution rejects inconsistent maker/checker/poster lifecycle metadata.

### M1.6b.3 — Atomic application use cases

- Split journal preparation/submission from posting. A newly submitted journal must be persisted as `PENDING_APPROVAL`, not posted.
- Approval must be tenant/ledger scoped and use a compare-and-set/transactional application port; it must not use the unscoped repository compatibility method.
- Posting must re-read/lock the current approved journal, re-evaluate policy and lifecycle state, and use the same atomic unit of work as journal/balance/idempotency/outbox writes.
- Do not persist approval event and journal in sequential independent repository transactions.
- Straight-through posting must be a separately explicit policy outcome, never inferred from `postedBy`, source type, amount, UI route or caller-provided flags.

## 4. Acceptance tests

- A newly created DRAFT journal cannot be posted directly.
- A policy-required journal becomes PENDING_APPROVAL and creates no ledger balance movement.
- A maker cannot approve their own journal when SoD is required.
- A caller-supplied actor string cannot substitute for verified principal context.
- A missing/denying policy adapter fails closed.
- A straight-through journal posts only with a positive, scoped, versioned policy decision.
- A pending or rejected journal cannot post; an approved journal can post once.
- Concurrent approvals/post attempts yield one canonical transition and one set of ledger/outbox effects.
- Tenant/ledger cross-scope reads and approval attempts fail.
- Any failure between journal, balance, idempotency and outbox writes rolls back the complete posting transaction.
- Replay returns the canonical posting result without duplicate balance movement or outbox emission.

## 5. Why this milestone is contract-first

The current repository does not expose a verified Security principal/policy contract in the canonical posting service, and its approval handler is unscoped and non-atomic. Simply changing the aggregate to reject DRAFT posting would disable the current posting use case; silently approving the newly created journal inside that service would preserve the bypass under a different name. The correct implementation therefore starts by wiring trusted Security and approval policy contracts, then migrates the lifecycle and persistence boundary together.

No runtime source, schema, migration or public API is changed by this contract document. Do not claim maker-checker enforcement is complete until the acceptance tests pass against the production adapter.
