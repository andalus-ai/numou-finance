# Accounting Journal Posting Transaction Boundary — M1.2

**Status:** Design decision / implementation gate  
**Scope:** General Ledger journal posting only  
**Owner:** `numou-accounting-adapter` for persistence mechanics; `numou-accounting-application` for orchestration

## Decision

Do not claim journal posting is atomic while the application coordinates repositories that each acquire their own JDBC connection. M1.2 will introduce one adapter-owned posting transaction that persists the complete posting batch on one JDBC connection and commits once.

The transaction must include every affected account balance update, journal header and lines, every domain event's outbox row, and the durable idempotency result (introduced in the following idempotency slice). Any failed write must roll back the entire write set.

## Verified current-state findings

- `PostgresAccountRepository.save` obtains a connection from the DataSource and executes its account upsert there.
- `PostgresJournalEntryRepository.save` obtains another connection and explicitly manages a local JDBC transaction for the journal header and lines.
- `PostgresOutboxRepository.save` obtains another connection for each outbox insert.
- `JournalPostingService.post` sequences account saves, journal save and outbox saves as separate repository operations.
- The journal adapter commits its local transaction before outbox persistence begins. A later outbox failure therefore cannot roll back the already committed journal or account changes.
- The adapter module declares PostgreSQL JDBC and Flyway dependencies but does not declare a Quarkus JTA transaction extension. The journal adapter's explicit local commit would also need to be removed or isolated before a JTA boundary could safely coordinate it.
- `processed_command` currently has a globally unique `request_id` primary key without tenant or ledger scope. It is not yet a safe tenant-scoped idempotency ledger.

These are structural findings from the adapter and migration code, not assumptions about runtime transaction behavior.

## Chosen persistence contract

Add an application port representing one posting commit, conceptually:

```java
interface JournalPostingUnitOfWork {
    Uni<PostingCommitResult> post(PostingRequest request);
}
```

The immutable request/result types must carry explicit tenant and ledger scope, journal intent, and stable source/idempotency identity. The application service remains responsible for command mapping, policy and compliance decisions. The adapter owns JDBC transaction mechanics.

The PostgreSQL implementation must:

1. Validate tenant and ledger scope before opening the transaction.
2. Open exactly one connection and disable auto-commit.
3. Lock all affected account rows in deterministic account-id order using tenant + ledger predicates and `FOR UPDATE`.
4. Reconstitute account aggregates from those locked rows and apply debit/credit effects through the existing Account domain behavior. Do not duplicate balance arithmetic in SQL or create another Money type.
5. Persist changed account state, immutable posted journal header and lines, and outbox events using that same connection.
6. Commit once after every write succeeds.
7. Roll back on every failure, preserving the original exception and attaching rollback failure as suppressed where possible.
8. Restore connection state and close the connection in all paths.

Reject a missing account, tenant/ledger mismatch, currency mismatch, immutable journal overwrite, unbalanced journal, or failed outbox write without partial persistence.

## Why not annotate the current service and stop there?

A transaction annotation alone is not sufficient evidence of atomicity. The command bus currently constructs `JournalPostingService` directly rather than invoking a CDI-managed transactional bean; the repositories acquire their own connections; and the journal repository manually commits its local transaction. A JTA-only patch without changing those boundaries would risk giving a false impression of atomicity.

If a later implementation chooses JTA instead of the single-connection unit-of-work port, it must prove that the invocation crosses a CDI transaction interceptor, every JDBC operation joins the same enlisted transaction, the journal adapter no longer commits independently, Mutiny worker execution retains transaction context, and rollback integration tests cover the complete write set.

Until then, the single-connection adapter-owned unit of work is the selected design.

## Concurrency and data integrity

- Lock affected account rows in a stable order within the transaction.
- Keep tenant and ledger predicates on every account and journal write.
- Enforce uniqueness for journal identity and source identity in the database, not only in an in-memory guard.
- Do not rely on a read-before-transaction balance snapshot for concurrent posting.
- Do not update balances until the transaction has locked and reloaded authoritative account rows.
- Keep posted journal rows immutable. Reversal is a separate linked journal entry; it must not mutate original posted lines.

## Implementation sequence

### M1.2a — Transactional persistence port
- Define immutable posting request/result contracts in the application module.
- Implement one PostgreSQL unit of work in the adapter.
- Extract/reuse row mapping and SQL binding logic rather than copying a second set of account/journal mappers.
- Move balance mutation into the locked transaction using the existing Account aggregate.
- Persist journal and outbox in the same transaction.
- Keep the old repository path available only for non-posting use cases until callers are migrated; do not silently route posting through multiple paths.

### M1.2b — Canonical service integration
- Change `JournalPostingService` to call the unit-of-work port once for the durable commit.
- Keep fiscal-period, compliance and rule checks before commit, but re-check mutable posting constraints that can race (period lock and account state) inside the persistence boundary or under an explicit lock.
- Remove inline projection publication from the posting path. Projections consume committed outbox records and must be replay-safe.
- Inventory and migrate `GeneralLedgerService` callers so it delegates to the canonical use case rather than retaining a second posting algorithm.

### M1.2c — Durable idempotency
- Replace the globally keyed `processed_command` design with tenant/ledger-scoped idempotency identity.
- Store command type, stable source identity, payload hash, result journal id and processed timestamp in the same transaction as journal and outbox.
- Same key + same payload returns the original result; same key + different payload is a conflict.
- Enforce identity with a database unique constraint so concurrent application instances cannot post duplicates.

## Required verification

PostgreSQL integration tests must use the real adapter and verify:

1. Successful posting persists account balances, journal header/lines, outbox and idempotency result together.
2. Forced failure after account updates but before journal completion leaves no account changes.
3. Forced outbox insert failure rolls back account and journal writes.
4. Missing account or cross-tenant/cross-ledger account id is rejected with no writes.
5. Concurrent postings against the same account do not lose balance updates.
6. Concurrent requests with the same idempotency key produce one journal and one logical result.
7. A posted journal cannot be overwritten; reversal is a separate linked entry.
8. Event rows are tenant/ledger scoped and dispatch only after commit.

Unit tests alone are insufficient to prove JDBC transaction behavior. CI must run the adapter's PostgreSQL Testcontainers tests.

## Non-goals

- Do not move Payment, Wallet, Treasury, Tax, Asset, Document or Syirkah domain ownership into Accounting.
- Do not introduce a second Money abstraction.
- Do not redesign every Accounting repository in this milestone.
- Do not claim atomic posting until the PostgreSQL integration tests above pass.
