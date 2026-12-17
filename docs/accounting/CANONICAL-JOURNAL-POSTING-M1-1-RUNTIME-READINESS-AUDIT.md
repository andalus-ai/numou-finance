# Canonical Journal Posting M1.1 — Runtime Readiness and Consumer Audit

## Decision

Do not change the journal aggregate schema or enable a new posting route in this milestone yet. The current `main` tree contains a canonical `JournalPostingService` and an atomic PostgreSQL unit of work, but the CQRS handler wiring is inconsistent with that service API, while the legacy general-ledger service and REST reads still expose unsafe or incompatible paths.

This is a source audit and remediation gate. It intentionally makes no runtime or database changes.

## Findings

### P0 — Canonical handler and service constructor are out of sync

`PostJournalEntryHandler` has a compatibility constructor that calls:

```java
new JournalPostingService(
    journalEntryRepository, accountRepository, fiscalPeriodRepository,
    outboxRepository, projectionRegistry, complianceEngine, rulePipeline)
```

The current `JournalPostingService` declares only a four-argument constructor:

```java
JournalPostingService(
    FiscalPeriodRepository fiscalPeriodRepository,
    JournalPostingUnitOfWork unitOfWork,
    AccountingComplianceEngine complianceEngine,
    ComplianceRulePipeline rulePipeline)
```

The application test `CqrsAndOutboxTest` still uses the seven-argument handler constructor. This is a compile-time API mismatch in the current source tree, not merely a future design concern. Before M1.1 changes, align composition roots and tests to construct one `JournalPostingService` with the `JournalPostingUnitOfWork`; remove the obsolete compatibility constructor rather than reintroducing repository-by-repository posting.

### P0 — REST reads call repository methods deliberately disabled by PostgreSQL

`JournalEntryResource.listEntries()` calls unscoped `findAll()`; `getEntry()` calls unscoped `findById(id)`. The PostgreSQL repository explicitly deprecates both methods and returns failed `Uni` values with `UnsupportedOperationException`.

The REST resource also has no explicit tenant/ledger scope in these method signatures. Replace these with an authenticated request scope (tenant + ledger) and scoped repository calls. Do not restore unscoped persistence methods to make the endpoints appear to work. Apply the same scope discipline to all list/detail/approve/reverse command paths and verify authorization at the application boundary.

### P1 — Legacy GeneralLedgerService remains an independent, unsafe posting algorithm

`GeneralLedgerService.postJournalEntry()` independently:
- creates and posts a journal using `Instant.now()`;
- resolves a fiscal period through the deprecated unscoped lookup;
- permits posting when no fiscal period is found;
- reads accounts through deprecated unscoped methods;
- mutates and saves accounts sequentially, then saves the journal separately;
- does not commit the journal and outbox effects through `JournalPostingUnitOfWork`.

The test `GeneralLedgerAndReportingServiceTest` directly exercises this legacy service. The production tree contains the service class; a full external consumer audit is still required across downstream repositories before removing or changing its public API.

Required migration:
1. Inventory all in-repository and downstream construction/call sites.
2. Route every posting caller through the same canonical `JournalPostingService`.
3. Preserve a deprecated facade only if needed for source compatibility, with delegation to the canonical service and no posting logic.
4. Remove the legacy implementation only after downstream migration and contract tests.

### P1 — Canonical service still derives accounting date from wall-clock entry timestamp

`JournalPostingService` uses `Instant.now()` for `entryDate` and derives the fiscal accounting date in UTC. `PostJournalEntryCommand` has no explicit accounting date, stable command/idempotency key, correlation ID, or causation ID.

For accounting correctness, accounting date must be an explicit business input (or a documented, deterministic policy), distinct from technical creation time. The command must carry a stable idempotency identity and trace metadata. A generated journal ID is not a substitute for idempotency because a retry can create a second ID.

### P1 — Existing schema and aggregate have one timestamp with two meanings

The V2 schema has both `entry_date` and `created_at`, but the domain aggregate exposes only `entryDate`. The PostgreSQL mapper reads and writes `entry_date`; it does not reconstitute `created_at` into the domain. The current command/service has no accounting-date input.

Do not reinterpret or rename the existing `entry_date` column in place. Introduce distinct `accounting_date` and technical `created_at` semantics through an additive migration, backfill accounting date from existing `entry_date` using a documented timezone policy, and retain the original timestamp for historical compatibility. Update all mappers, reports, filters, and exports in the same coordinated migration.

### P1 — Atomic unit of work is useful but not yet idempotent

`PostgresJournalPostingUnitOfWork` commits locked account balances, journal header/lines, and outbox events in one JDBC transaction. It sorts account IDs before locking, which is a useful deadlock-reduction measure.

However, its contract accepts only the posted journal and outbox events. There is no durable command identity, request fingerprint, or replay result in this unit of work. The existing `processed_command` table (V7) is not shown integrated into this commit boundary. A retried command can therefore not yet be proven to return the original result without reapplying balance effects.

Add durable tenant/ledger-scoped idempotency in the same transaction as journal, balance, and outbox writes. Same key + same semantic payload must return the original result; same key + different payload must conflict. Enforce uniqueness in PostgreSQL and test concurrent requests.

### P1 — Missing fiscal period is not fail-closed

The canonical service rejects a closed period only when a period exists and strict locking is enabled. If no matching period exists, it currently proceeds. Accounting posting should fail closed when the ledger's accounting-period policy requires an active period. Make the policy explicit and test missing, open, closed, locked, and overlapping period cases.

### P2 — Journal reversal lifecycle needs a coordinated decision

The aggregate supports both a linked storno reversal aggregate (`createStornoReversal`) and a mutation of the original posted journal to `REVERSED` (`markReversed`). The repository persists the latter as a status update while preserving original lines. The PostgreSQL repository test explicitly verifies this behavior.

Before changing the model, decide and document whether the authoritative accounting record is:
- an immutable posted journal plus a separately posted, linked reversal journal; or
- a mutable lifecycle status on the original plus a linked reversal record.

For an auditable ledger, prefer immutable posted journal facts and a separately posted reversal journal, with an explicit relationship and reconciliation rules. Treat this as a separate migration because existing consumers and reports may depend on `REVERSED`.

## Existing assets to reuse

- `JournalPostingService`: canonical application orchestration.
- `JournalPostingUnitOfWork`: atomic posting persistence port.
- `PostgresJournalPostingUnitOfWork`: transaction boundary for locked balances, journal, and outbox.
- `PostgresJournalEntryRepository`: tenant/ledger-scoped aggregate persistence.
- `processed_command` (V7): assess and integrate rather than creating a second idempotency store.
- Scoped `FiscalPeriodRepository` methods and V15 tenant/ledger fiscal-period constraints.
- Foundation `Money`; do not add another accounting-specific Money type.

## M1.1 implementation sequence

1. Restore a compiling canonical composition path: inject `JournalPostingService` directly into `PostJournalEntryHandler`; update `CqrsAndOutboxTest` to use a test `JournalPostingUnitOfWork` fake that commits all effects atomically in memory.
2. Migrate or deprecate the legacy `GeneralLedgerService` posting method; retain reporting functionality only if it is genuinely owned there.
3. Scope REST list/detail and all mutation commands from authenticated tenant + ledger context; remove unscoped resource calls.
4. Add explicit accounting date and stable command identity/trace metadata to the command and aggregate, with additive schema/backfill.
5. Integrate idempotency into the PostgreSQL unit of work; test concurrent replay and payload conflict.
6. Enforce the documented fiscal-period policy, including missing-period behavior.
7. Run accounting application and adapter tests, PostgreSQL Testcontainers migrations, and the root Finance reactor before considering merge.

## Verification status

- Source inspection: completed for the canonical handler/service, legacy service, command, aggregate, repository port and PostgreSQL implementation, unit-of-work port and adapter, REST resource, and journal migrations V2/V3/V7/V14/V15/V16.
- Maven tests: not run; this environment has no local checkout/build runtime for the repository.
- Important: the constructor mismatch above should be verified by CI immediately. No claim is made that the current main branch builds.
