# Accounting M1.2e — Immutable journal reversal audit and implementation gate

## Decision

A posted journal must remain an immutable historical fact. A correction is a new posted journal linked to the original; the original must not be rewritten into a different lifecycle state merely to represent that correction.

The current implementation is not ready for a narrow status-field change. Reversal is implemented twice and both paths bypass the canonical atomic journal-posting unit of work.

## Source audit (current main)

### 1. Two independent reversal algorithms

- `JournalEntryReversalService.reverseJournalEntry(...)` loads by unscoped journal ID, constructs and posts a reversal, mutates the original with `markReversed`, updates account balances one by one, then saves the original and reversal separately.
- `ReverseJournalEntryHandler.handle(...)` has a second implementation. It uses tenant/ledger-scoped reads, but still independently constructs the reversal, mutates the original, updates account balances through sequential repository calls, saves both journals separately, and publishes events/projections inline.
- These are two sources of accounting behavior. The service is not a safe compatibility facade for the handler and neither path uses `JournalPostingService` / `JournalPostingUnitOfWork`.

### 2. The original journal is mutated

- `JournalEntry.markReversed(...)` changes the original status from `POSTED` to `REVERSED` and writes reversal metadata.
- The reversal aggregate itself is a separate journal with inverse lines and a reference to the original.
- Persisting both records sequentially means a failure can leave only one side of the correction durable.
- A posted journal should remain `POSTED`; the existence of a linked reversal should be represented as a separate relationship/derived view, not by rewriting the original posted fact.

### 3. Reversal is not atomic

- The handler mutates account balances using individual `AccountRepository.save` calls.
- It then saves original and reversal journals independently.
- Outbox persistence and projection publication occur after those writes, also outside the canonical posting transaction.
- A mid-sequence failure can leave balances, journal rows and events inconsistent.
- Reversal must use the same atomic transaction boundary as ordinary posting: source identity/idempotency, fiscal-period lock, deterministically locked accounts, immutable reversal journal and outbox rows in one commit.

### 4. Scope and replay gaps

- The legacy service uses unscoped `findById(entryId)` and `findById(accountId)`; it must not be used for tenant-owned production data.
- The CQRS command includes tenant and ledger but has a deprecated constructor that supplies default tenant/primary ledger. New callers must supply explicit scope.
- Neither reversal API accepts a durable source identity/idempotency key. Concurrent retries can create multiple reversal journals and apply inverse balances more than once.
- The reversal path must reject cross-tenant/cross-ledger references and must serialize competing reversal attempts for the same original journal.

### 5. Event correctness

- The handler drains events from the original aggregate after mutating its status, then associates them with the reversal ID in the outbox call.
- It publishes projections inline after persistence. This does not follow the canonical outbox-only posting contract.
- Reversal events must identify both original and reversal journal IDs, tenant, ledger, actor, reason, accounting date, correlation/causation and schema version. Projection consumers should receive them asynchronously from the outbox.

## Target behavior

1. Load and lock the original journal using tenant + ledger + journal ID inside the reversal transaction.
2. Require the original to be posted and verify no successful reversal already exists.
3. Validate the reversal accounting date against an open fiscal period using the same fiscal-period lock as ordinary posting. Do not assume the original period is still open.
4. Build a new reversal journal by inverting every line while preserving currency, base currency amounts, dimensions and Sharia contract metadata.
5. Keep the original journal status, lines, dates and audit fields unchanged.
6. Persist the new reversal through the canonical posting unit of work so account effects, journal, durable idempotency and outbox commit atomically.
7. Enforce one successful full reversal per original journal with a database uniqueness boundary; use a caller-supplied stable source identity for retry idempotency.
8. Return the original reversal ID on an exact retry; reject a conflicting request that reuses the same idempotency identity with different semantics.
9. Emit one versioned reversal event through the outbox. Do not publish projections inline.
10. Keep partial correction as a distinct adjustment workflow; do not overload full storno reversal semantics.

## Implementation sequence

### M1.2e-a — Canonical reversal contract and aggregate semantics
- Replace the two independent algorithms with one application use case.
- Make legacy entry points delegate to that use case; inventory callers before removing constructors.
- Remove the original-journal status mutation from the new path. Preserve read compatibility for historical `REVERSED` rows during migration.

### M1.2e-b — Atomic reversal transaction
- Extend the existing posting unit-of-work contract with an explicit reversal operation, or add a narrowly scoped reversal operation to the same adapter-owned transaction boundary.
- Lock original journal first, then fiscal period, then account rows in a globally documented order. Ordinary posting must not acquire these locks in the opposite order.
- Add a unique constraint for one full reversal per tenant + ledger + original journal, and durable reversal request identity.
- Persist the reversal journal, account projection changes and outbox event in the same JDBC transaction.

### M1.2e-c — Migration and compatibility
- Add a forward-only migration and backfill/validation plan for historical original/reversal links.
- Do not silently reinterpret existing `REVERSED` records. Detect ambiguous or duplicate historical reversals and quarantine them for reconciliation.
- Preserve API compatibility only where safe; deprecated default-scope constructors must not be used by production entry points.

## Acceptance tests

- Original posted journal remains byte-for-byte semantically unchanged after reversal.
- Reversal lines exactly invert original debit/credit values, currency, base amounts, dimensions and contract metadata.
- A missing account, closed/missing fiscal period, outbox failure or journal persistence failure rolls back every write.
- Concurrent attempts to reverse the same original create exactly one reversal and apply balances once.
- Same source identity + same payload returns the same reversal ID; same identity + different payload is rejected.
- Tenant and ledger isolation is enforced in every read, lock, uniqueness constraint and write.
- Reversal after original period close uses an explicitly selected open correction period; it does not silently post back into a closed period.
- Reversal event is emitted once and projection consumers are replay-safe.
- Existing historical `REVERSED` rows remain readable during migration.

## Non-goals

- No new Money type; use Foundation Money.
- No parallel ledger or direct account mutation path outside the canonical unit of work.
- No tax, payment, wallet or Syirkah contract ownership changes.
- No automatic partial reversal behavior in the full-storno command.

## Verification status

This is a source-audit/design-gate change. It does not change runtime behavior or schema. The source findings were inspected against current `main`; Maven tests are not applicable to this documentation-only milestone. The next implementation PR must add unit and PostgreSQL/Testcontainers coverage before it is considered complete.


## M1.2e-b implementation status — in review

The implementation branch introduces the following changes:

- `ReverseJournalEntryCommand` now carries an explicit accounting date and stable idempotency key; the old constructors remain deprecated compatibility bridges.
- `JournalEntryReversalService` delegates all durable work to the atomic posting unit-of-work port. It no longer changes the original journal status or saves accounts/journals/outbox separately.
- The PostgreSQL unit of work locks the original journal in tenant/ledger scope, reserves the existing journal-posting idempotency identity, validates an existing OPEN correction period, locks affected accounts in deterministic order, and commits the reversal journal, balances and outbox together.
- The original journal remains POSTED. The reversal is a separate POSTED journal whose `reversal_of_entry_id` points to the original.
- A versioned `JournalEntryReversed` JSON outbox payload identifies both journal IDs, tenant, ledger, accounting date, actor and reason.
- Migration V18 adds a partial unique index for one POSTED reversal per original. It deliberately fails if historical duplicate reversal links are found, requiring reconciliation before rollout.

### Remaining verification gate

This branch is not production-ready until CI and PostgreSQL/Testcontainers coverage prove: concurrent attempts with the same and different idempotency keys; same-key payload conflict; cross-tenant/ledger isolation; closed/missing period rejection; missing account and outbox/journal persistence rollback; and exact original-journal immutability. The current in-memory application test is only a contract regression test and is not a substitute for adapter concurrency tests.
