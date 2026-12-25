# M1.2e-b — Atomic Immutable Journal Reversal Contract

**Status:** design gate; implementation is not complete.  
**Baseline:** `feat/accounting-canonical-reversal-use-case-m12e-a` (PR #72).  
**Purpose:** define the persistence and concurrency contract before changing the reversal write path.

## 1. Current source findings

The current M1.2e-a application service centralizes orchestration, but it is not transaction-safe:

- It loads the original journal by tenant and ledger, creates a storno reversal, and calls `original.markReversed(...)`.
- It then updates each account through independent repository calls, saves the mutated original, saves the reversal, and saves outbox events independently.
- The command carries tenant, ledger, original journal ID, actor, and reason, but no explicit accounting date or stable idempotency key.
- `JournalEntry.createStornoReversal(...)` correctly swaps debit/credit and base debit/base credit while retaining account, Sharia contract metadata, and dimensions. It also raises `JournalEntryReversed` on the original aggregate.
- `PostgresJournalPostingUnitOfWork` already provides the adapter-owned, single-JDBC-connection transaction for ordinary posting, including durable source idempotency, fiscal-period locking, deterministic account-row locking, journal persistence, and outbox persistence.
- The ordinary posting transaction currently orders its locks as idempotency reservation, fiscal period, account rows, journal write, then outbox write. PR #68 added the fiscal-period row lock shared with period close.
- `PostgresJournalEntryRepository.saveWithinTransaction` still supports the legacy POSTED-to-REVERSED transition. That compatibility path must not be used by the new reversal use case.

## 2. Required invariants

1. A successful full reversal creates exactly one new `POSTED` journal in the same tenant and ledger.
2. The new journal's `reversal_of_entry_id` points to the original journal.
3. The original journal remains byte-for-byte unchanged at the business-column level: status stays `POSTED`; lines and audit metadata are not rewritten.
4. The reversal lines are exact inverses of the original lines:
   - debit and credit are swapped;
   - base debit and base credit are swapped;
   - account IDs, currencies, Sharia contract types, and dimensions are preserved;
   - descriptions may be prefixed with reversal context, but amounts and classification metadata may not be altered.
5. Only a journal in `POSTED` state can be fully reversed. A reversal journal cannot itself be reversed through this full-reversal command.
6. At most one full reversal exists for an original journal within a tenant and ledger, including under concurrent requests with different idempotency keys.
7. A repeated request with the same idempotency identity and same semantic fingerprint returns the original reversal journal ID without applying balances or emitting another event.
8. Reusing an idempotency identity with a different semantic fingerprint is rejected.
9. Reversal journal, account balance changes, idempotency reservation, and outbox event are one database transaction. Any failure rolls back all of them.
10. The reversal uses an explicit accounting date and must pass the same fiscal-period policy as normal posting. It must never silently inherit the original journal date or post into a closed period.
11. All reads and writes are tenant- and ledger-scoped in SQL. No unscoped repository fallback is allowed.
12. Outbox delivery is asynchronous and outbox-driven; no inline projection publication is part of the transaction.

## 3. Command contract to add

Extend `ReverseJournalEntryCommand` with:

- `LocalDate accountingDate` — required; this is the business posting date.
- `String idempotencyKey` — required, stable across client retries and scoped by tenant and ledger.
- `String correlationId` and `String causationId` — optional tracing metadata, not substitutes for idempotency.

Keep `journalEntryId`, `tenantId`, `ledgerId`, `reversedBy`, and `reason`. Reject blank actor, idempotency key, or reason according to the API's documented reason policy. Remove the deprecated constructor that silently defaults tenant and ledger as part of the implementation migration; callers must supply explicit scope.

Convert the accounting date to the repository's existing journal timestamp convention (UTC start of day) in one documented helper. Do not use `Instant.now()` as the accounting date.

## 4. Persistence contract

### Reuse the existing posting idempotency table

Do not create a second generic idempotency subsystem. Reuse `accounting.journal_posting_idempotency` with a dedicated source type such as `journal-reversal` and the caller's stable key as source ID.

The request fingerprint must include, using unambiguous length-prefixed canonical encoding:

- tenant ID and ledger ID;
- original journal ID;
- accounting date;
- actor and normalized reason;
- reversal operation/version.

Exclude generated reversal ID, generated entry number, timestamps, and tracing-only correlation/causation IDs. A retry must compute the same fingerprint even though the service generates a new candidate reversal ID.

The idempotency reservation must store the generated reversal journal ID. On conflict, lock/read the existing row and compare fingerprints before returning the stored ID.

### Enforce one full reversal per original

Add a forward-only migration with a partial unique index equivalent to:

```sql
CREATE UNIQUE INDEX uq_journal_one_full_reversal
    ON accounting.journal_entry (tenant_id, ledger_id, reversal_of_entry_id)
    WHERE reversal_of_entry_id IS NOT NULL;
```

Before creating the index, add a migration preflight that detects existing duplicate full reversals and fails with a diagnostic query/message. Do not delete, merge, or silently choose among historical rows. Resolve historical duplicates explicitly before deploying the constraint.

Also add a scoped lookup index for reversal relationship queries if the query plan demonstrates it is needed. Keep the original journal row's legacy `REVERSED` status readable for historical data; the new path must not write that state.

### Original-row lock and account locks

The adapter operation must lock the original journal row using tenant, ledger, and ID predicates with `SELECT ... FOR UPDATE`, then re-check that it is `POSTED` and is not itself a reversal.

The intended operation order is:

1. reserve/check reversal idempotency;
2. lock and validate the original journal row;
3. lock and validate the fiscal period for the explicit reversal accounting date;
4. lock all affected account rows in deterministic AccountId order;
5. apply inverse balances and insert the new reversal journal and lines;
6. persist the reversal outbox event;
7. commit.

This is a proposed ordering, not yet a proven global lock-order guarantee. Before implementation, audit every transaction that can lock journal rows, fiscal periods, and account rows (including approval, close, and legacy reversal paths). Ensure there is no inverse acquisition order that can deadlock with this sequence. Keep the ordinary posting order from PR #68 intact unless a reviewed cross-use-case change is required.

The adapter must use the same JDBC connection for every write. Do not call `AccountRepository.save`, `JournalEntryRepository.save`, or `OutboxRepository.save` from inside this transaction; use connection-aware persistence helpers.

## 5. Outbox event contract

Emit one versioned `JournalEntryReversed` event from the newly created reversal transaction. The event must include:

- event ID and schema version;
- tenant ID and ledger ID;
- original journal ID and reversal journal ID;
- actor, reason, and accounting date;
- occurred-at timestamp;
- correlation ID and causation ID when supplied.

Serialize a structured payload using the project's configured JSON serializer. Do not use Java record `toString()` or Base64-wrapped `toString()` as an event contract. The event's aggregate identity should be the reversal journal, while the payload explicitly identifies the original journal.

## 6. Domain model boundary

The current `JournalEntry` aggregate's `markReversed` method mutates the original status and reversal metadata. Do not call it in the new path.

The reversal aggregate may retain `reversalOfEntryId`, `reversalDate`, and `reversedBy`. The original-to-reversal relationship is derived by querying reversal rows; do not store the generated reversal ID by mutating the original aggregate.

A follow-up domain cleanup may deprecate or remove `markReversed` after all legacy callers and historical compatibility paths are accounted for. Do not remove it in a way that breaks historical reconstitution or read APIs.

## 7. Required PostgreSQL integration tests

Use Testcontainers against PostgreSQL and verify:

- original journal status, header fields, and lines remain unchanged after reversal;
- inverse debit/credit and base amounts, including multi-currency lines;
- Sharia contract metadata and dimensions are preserved;
- missing original, wrong tenant, wrong ledger, non-POSTED original, and reversal-of-reversal are rejected;
- missing/closed fiscal period behavior matches the configured strict-period policy;
- missing or inactive account fails without partial balance changes;
- outbox insert failure rolls back balances, reversal journal, and idempotency reservation;
- same-key/same-payload concurrent replay returns one reversal ID and writes one reversal/event;
- same-key/different-payload replay is rejected;
- different keys concurrently reversing the same original produce exactly one reversal and one successful balance application;
- a retry after the period closes still returns the already-committed reversal ID;
- unrelated tenant/ledger rows are not read or modified.

Unit tests should additionally cover canonical fingerprint stability and inverse-line construction.

## 8. Implementation sequencing

1. Audit all transaction lock paths and inspect existing schema constraints / historical reversal rows.
2. Add command fields and validation, plus a pure domain operation that creates an inverse journal without mutating the original.
3. Add an explicit reversal operation to the existing `JournalPostingUnitOfWork` port and implement it inside `PostgresJournalPostingUnitOfWork`; do not add a second UoW abstraction.
4. Add the migration preflight, unique partial index, and durable idempotency reuse.
5. Replace M1.2e-a's repository-by-repository service sequence with the single UoW operation.
6. Remove the old handler/service algorithm and legacy write call sites only after all callers are migrated.
7. Add the integration tests above and run the full Accounting adapter test suite plus repository CI.

## 9. Explicit non-goals

- Partial reversal / adjustment journals. Those require a separate command and policy.
- Rewriting historical `REVERSED` rows.
- Rebuilding account balances or changing the accounting projection model.
- Changing the ordinary posting lock protocol from PR #68 without a separate reviewed reason.
- Replacing the existing posting idempotency table with a new generic framework.

**Completion rule:** M1.2e-b is not complete until the atomic adapter path, migration, and PostgreSQL concurrency/rollback tests are implemented and passing. This document alone is a design gate, not production hardening.
