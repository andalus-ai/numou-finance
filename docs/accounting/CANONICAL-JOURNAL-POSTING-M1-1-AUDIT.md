# Canonical Journal Posting M1.1 — Contract and Orchestration Audit

**Status:** M1.1 implementation plan; not a claim that M1.1 is complete.
**Baseline:** `main` at `4030df8f4e8c357b968bea729becfe768d4793cd`.

## Findings

### 1. CQRS posting already delegates, but the migration is incomplete

`PostJournalEntryHandler` has a preferred constructor accepting `JournalPostingService`, and `handle` delegates directly to `postingService.post(command)`. This is the correct adapter shape.

However, the compatibility constructor still assembles `JournalPostingService` from repositories and projection/compliance dependencies. This is source-compatible but permits multiple independently composed instances. The composition root should produce one service/use-case instance and inject it into all adapters.

### 2. A second posting algorithm remains

`GeneralLedgerService.postJournalEntry` independently:
- constructs `JournalEntry`;
- maps command lines into Foundation `Money`;
- validates and posts the journal;
- looks up a fiscal period using the deprecated unscoped method;
- loads accounts through deprecated unscoped methods;
- mutates account balances and persists accounts and journal.

This violates the one-canonical-use-case rule in `AGENTS.md`. It must become a compatibility facade delegating to the canonical posting use case. Do not retain its old algorithm.

Its current constructor does not provide the outbox, projection and compliance-rule dependencies required by `JournalPostingService`. Migration must therefore inventory all constructors/consumers and update the composition root, rather than attempting an unsafe internal delegation or creating a second partial posting service.

### 3. The command does not carry accounting date or idempotency identity

Current `PostJournalEntryCommand` carries:
- journal entry ID;
- tenant and ledger;
- description/reference;
- lines;
- source type and source ID;
- posted-by actor.

It does not carry:
- accounting date (business-effective date);
- explicit idempotency key / command identity;
- correlation and causation metadata.

The service derives the fiscal-period date from `JournalEntry.entryDate`, which is generated from `Instant.now()`. This conflates creation timestamp with accounting date and makes backdated postings unreliable.

M1.1 should add an explicit `LocalDate accountingDate` and stable source-command identity to the canonical contract. Preserve source compatibility with a clearly deprecated constructor only for existing internal callers; reject missing accounting date in new production entry points. Do not silently substitute the server's current date for new integration requests.

### 4. Journal model and persistence currently have one timestamp

`JournalEntry` currently stores `entryDate` as an `Instant`; its constructors and reconstitution path do not preserve a distinct accounting date. M1.1 must model both:
- `createdAt`: immutable server-side creation/audit timestamp;
- `accountingDate`: business-effective date used for fiscal-period resolution and financial reporting.

Before adding the field, inventory all constructors, reconstitution callers, Postgres schema and query/report consumers. Add a staged nullable/backfill migration for existing records, then enforce non-null for new writes. Do not overload or reinterpret the existing timestamp without migration.

### 5. Idempotency must be separated into contract and durability

M1.1 adds the stable identity to the command and defines replay semantics. Durable storage, concurrency/unique constraints and transactionally committed result records belong to M1.2/M1.3. An in-memory guard is not a substitute for durable idempotency.

## Target M1.1 design

- Introduce a single public application use-case interface (or explicitly designate `JournalPostingService` as that API) and make CQRS, REST, compatibility services and integrations depend on it.
- Make `JournalPostingService` the only class that constructs and posts journal entries.
- Update `GeneralLedgerService` to a deprecated facade delegating to the canonical use case; remove its posting algorithm after callers migrate.
- Add explicit accounting date, source identity, idempotency key, actor, correlation and causation metadata to the command.
- Add `accountingDate` to the journal model and persistence reconstitution contract, preserving `createdAt` separately.
- Resolve periods by `(tenant, ledger, accountingDate)`; missing/closed-period enforcement is completed in M1.3 but M1.1 must not make missing periods appear valid.
- Keep Foundation `Money` as the only Money type.
- Preserve old constructors temporarily, mark them deprecated, and prevent new integration code from using default tenant/ledger or implicit-date compatibility paths.

## Required source inventory before code changes

1. All `GeneralLedgerService` constructors, producers, CDI injection points and call sites.
2. All `PostJournalEntryCommand` constructors/builders and REST/event consumers.
3. All `JournalEntry` constructors, reconstitution call sites, Postgres header schema/mappers and reporting queries.
4. Existing source identity/idempotency abstractions under application hardening and any Finance-wide command identity conventions.
5. Tests that assert journal entry date, period selection, compatibility constructors and handler wiring.

## Acceptance criteria

- Exactly one class performs journal construction and posting.
- `GeneralLedgerService` contains no posting algorithm and delegates to the canonical use case.
- New posting contracts require explicit tenant, ledger and accounting date.
- Creation timestamp and accounting date are distinct and persisted/reconstituted correctly.
- Source identity and idempotency key are present in the command; durability is verified in the later persistence milestone.
- Existing consumers compile through a deliberate compatibility migration.
- Tests cover backdated entries, period selection, explicit scope, legacy constructor deprecation and single-use-case delegation.
- No root/module Maven build is claimed until it has actually run in CI or a local checkout.

## Non-goals

M1.1 does not implement transaction/unit-of-work persistence, durable idempotency constraints, asynchronous outbox relay or immutable reversal migration. Those remain M1.2/M1.3 gates. No Payables-specific journal writer is introduced.
