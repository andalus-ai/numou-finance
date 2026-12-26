# Accounting Posting and Ledger Integrity Audit — M1.5

**Status:** Source-level audit; remediation deferred to focused, test-backed changes.  
**Baseline:** `main` at `d203978239afc55ddb3178a9db4ef3246901f635`.

## 1. Executive assessment

The accounting implementation has several valuable integrity mechanisms already present: tenant/ledger-scoped repositories, balanced journal validation, a PostgreSQL posting unit of work, source idempotency reservations, transactional outbox writes, fiscal-period row locking, immutable reversal intent, and database uniqueness constraints.

However, the current source also contains release-blocking inconsistencies and correctness risks. In particular:

1. The current `ReverseJournalEntryCommand` record declares duplicate record components (`accountingDate` and `idempotencyKey`). A Java record cannot declare the same component twice; this is a compile blocker if the checked-in source is exact.
2. Two migration files use the same Flyway version `V18`. Flyway requires unique migration versions; this creates a migration validation/startup blocker.
3. The canonical `JournalPostingService` constructs a new DRAFT journal and calls `post()` directly. The aggregate permits posting from DRAFT as well as APPROVED, so this path bypasses the intended maker-checker approval state transition.
4. The fiscal-period check in `JournalPostingService` only rejects a closed/missing period when an optional period is present and strict locking is enabled. The PostgreSQL unit of work independently locks and validates an existing period only when found; normal posting currently permits no matching period.
5. `JournalEntryReversalService` and `PostgresJournalPostingUnitOfWork` have overlapping reversal implementation paths and signatures. The application port's primary reversal contract is not obviously the same contract as the newer snapshot/fingerprint overload in the adapter. These paths need one canonical API and explicit contract tests.
6. `FiscalPeriodService.performYearEndClosing` is an unscoped, deprecated legacy sweep. It calls `accountRepository.findAll()`, creates a default-tenant/default-ledger journal and persists it through a repository save path instead of the atomic posting unit of work. It must remain unavailable to tenant-aware production endpoints until replaced.

Do not treat these findings as proof that every deployment currently fails: confirm the active migration runner, source compilation and runtime profile in CI. They are concrete source-level defects or risks that need resolution before production-readiness claims.

## 2. Existing integrity controls worth preserving

| Control | Evidence in current source | Assessment |
|---|---|---|
| Double-entry balance | `JournalEntry.validateBalanceInvariant()` compares Money totals numerically and rejects zero-value/empty journals | Preserve and add currency/mixed-currency invariant tests |
| Journal immutability | Lines can only be added while DRAFT; reversal is represented as a separate inverse journal | Preserve append-only correction model |
| Tenant/ledger scoping | `JournalEntryRepository` and `FiscalPeriodRepository` scoped read APIs; PostgreSQL queries include both | Good direction; audit every adapter and REST entry point |
| Atomic posting | `JournalPostingUnitOfWork.commit()` and PostgreSQL adapter write journal, account balances and outbox in one transaction | Strong design; verify no alternate production write path |
| Source idempotency | Migration V17 plus unique tenant/ledger/source identity and request fingerprint | Preserve; test same-key/same-payload replay and same-key/different-payload conflict |
| Fiscal-period serialization | PostgreSQL posting UOW locks the matching period row before account rows | Preserve consistent lock order; define behavior when no period exists |
| Reversal uniqueness | V18 migration(s) add uniqueness and scope constraints; UOW locks original and checks prior reversal | Resolve duplicate migration version and consolidate invariant |
| Transactional outbox | Posting UOW persists outbox records in the same transaction as journal and balance updates | Verify event schema, delivery retries and consumer idempotency |
| Reversal approval | V19 persists scoped approval requests and append-only approval events | Verify authorization and atomic consumption with reversal |

## 3. Critical findings

### 3.1 Duplicate Java record components

File: `accounting/numou-accounting-application/src/main/java/tech/kayys/numou/accounting/application/api/command/ReverseJournalEntryCommand.java`

The record component list contains `LocalDate accountingDate` and `String idempotencyKey` twice. This is illegal Java record syntax. The compatibility constructors also appear inconsistent with the declared canonical component order. Resolve the record signature first, then update constructor compatibility tests and all callers. Do not infer the intended component list without checking the current consumers and recent commits.

### 3.2 Duplicate Flyway V18

Files:
- `V18__immutable_journal_reversal_uniqueness.sql`
- `V18__one_posted_reversal_per_journal.sql`

Both are registered under migration version 18. Rename/resequence one migration only after checking whether either has been applied in any environment. For deployed databases, changing a migration that has already been applied is unsafe; use a new forward-only migration and reconcile schema history. Also consolidate the overlapping uniqueness strategy: the first creates an unconditional partial unique index for any reversal row, while the second creates a partial unique index for POSTED reversal rows. These constraints are not identical and may conflict with legacy reversal semantics.

### 3.3 Maker-checker bypass in canonical posting

Files:
- `JournalEntry.java`: `post(String)` accepts both DRAFT and APPROVED.
- `JournalPostingService.java`: creates a fresh DRAFT aggregate and calls `entry.post(...)` immediately.
- `PostJournalEntryHandler.java`: delegates directly to this service.

The application posting path therefore bypasses `PENDING_APPROVAL` / `APPROVED` even though the aggregate exposes maker-checker metadata and approval transitions. Decide explicitly which posting commands are eligible for straight-through posting and which require approval. Enforce the policy in the application use case and test that a maker cannot approve their own entry where segregation-of-duties policy applies. Do not rely on the aggregate's permissive DRAFT-to-POSTED transition as an approval control.

### 3.4 Missing fiscal period behavior

The application pre-check only rejects a present non-open period when strict period locking is enabled. The PostgreSQL UOW's `lockAndValidateFiscalPeriod` also allows a post when no period row matches the accounting date. Define a single policy:
- require exactly one open fiscal period for all production postings (recommended for ledger integrity); or
- explicitly permit unassigned-period postings only for a named migration/import workflow with separate authorization and audit evidence.

The database exclusion constraint already prevents overlapping date ranges within tenant/ledger scope. Add tests for no period, closed period, locked period, boundary dates and concurrent close-vs-post.

### 3.5 Reversal command and use-case contract drift

The application port declares `reverse(originalId, reversalEntry, events, sourceType, sourceId)`. The PostgreSQL adapter additionally contains a newer overload accepting an original snapshot, idempotency key and request fingerprint. `JournalEntryReversalService` currently calls the first shape. This leaves the newer fingerprint validation/contract path at risk of being bypassed by the canonical service. Consolidate on one contract that carries explicit tenant/ledger scope, stable source identity, canonical request fingerprint, original journal identity and immutable reversal data.

Also verify whether the original journal should remain POSTED with a separate reversal row (immutable history) or transition to REVERSED. The code currently has both `markReversed` and an immutable reversal path; choose one persisted status model and ensure reports do not count both the original and reversal incorrectly.

### 3.6 Legacy year-end close path

`FiscalPeriodService.performYearEndClosing` is deprecated but still implemented. It uses unscoped `accountRepository.findAll()`, default tenant/ledger scope, a hard-coded USD default for the running total, and direct `journalEntryRepository.save()`. It bypasses the canonical atomic posting unit of work and its outbox/idempotency controls. Keep it off production endpoints and replace it with a scoped close command that uses account balances in their actual currencies and posts through the same atomic UOW.

## 4. Additional audit points

- The in-memory `IdempotencyGuard` is process-local and volatile. It must not be used as the authoritative production idempotency mechanism; the database reservation is the durable control.
- `JournalPostingService` generates an entry timestamp internally. For reproducible source-event posting, the command should carry an explicit accounting date/time or a trusted source effective date, while retaining server receipt time separately.
- Journal line validation should reject negative amounts, zero-sided lines, lines with both debit and credit, and mixed currencies unless the ledger explicitly supports multi-currency balancing with base-currency evidence.
- Ensure account balance updates, journal rows, idempotency reservation and outbox writes share one transaction and a deterministic account-lock order. Verify retry behavior after transaction rollback.
- Verify that outbox payloads are versioned structured JSON. Base64-encoding `event.toString()` is not a stable integration schema.
- Confirm that journal approval and reversal approval use authenticated principal IDs resolved server-side, and enforce separation of duties at the command boundary.
- Confirm tenant and ledger identity cannot be supplied or overridden by untrusted request fields without authorization.
- Verify year-end close, financial close, period reopen and lock operations emit durable audit evidence and serialize against posting.

## 5. Recommended remediation order

1. **Build/migration blockers:** fix the duplicate record components and unique Flyway versioning; run module compilation and migration validation against a clean database and a representative upgraded schema.
2. **Posting authorization:** enforce maker-checker policy in the canonical posting use case; add SoD and straight-through posting policy tests.
3. **Fiscal-period invariant:** require an open period in production and ensure period close/post locking is race-safe.
4. **One reversal contract:** consolidate the port, service and adapter around stable idempotency and fingerprint semantics; add replay, conflict, duplicate reversal and concurrent reversal tests.
5. **Remove unsafe legacy close path:** replace with scoped, atomic posting; test multi-currency year-end balances.
6. **Evidence and observability:** stable versioned outbox payloads, immutable audit trail, correlation/causation and reconciliation reports.
7. **Release gate:** root reactor build, all accounting module tests, PostgreSQL integration tests, Flyway clean+migrate validation, upgrade-path test, tenant isolation tests and consumer compatibility checks.

## 6. Explicit non-goals

- No production source behavior, database migration, schema or API was changed by this audit.
- No migration file was renamed because deployed schema history is unknown.
- No journal state transition was changed because maker-checker policy and existing clients need inventory.
- No claim is made that current production databases are clean or that all migrations have been applied.
- No Maven build or database integration test was run as part of this documentation-only audit.

## 7. Acceptance criteria

- [ ] Accounting application and adapter compile on the repository's declared Java/Quarkus platform.
- [ ] Flyway sees one unique version per migration and clean/upgraded database validation succeeds.
- [ ] Posting cannot bypass required maker-checker policy.
- [ ] Every production posting is scoped to tenant, ledger and an authorized open fiscal period.
- [ ] Journal, balances, idempotency record and outbox commit atomically.
- [ ] Reversal is deterministic, retry-safe, one-per-original and uses one canonical application-port contract.
- [ ] Year-end close is tenant/ledger scoped, multi-currency safe and uses atomic posting.
- [ ] Tenant isolation, concurrency, rollback, replay and audit tests pass.
