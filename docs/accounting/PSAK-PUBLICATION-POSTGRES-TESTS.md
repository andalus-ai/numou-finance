# PSAK publication PostgreSQL integration tests

`PostgresStandardPublicationUnitOfWorkTest` runs against an isolated PostgreSQL 16 Testcontainers database. It creates the four-table persistence surface used by the publication unit of work, with relevant column types and keys from migrations V20, V8 and V3.

## Covered invariants

- Registration appends the release, initial `REGISTERED` lifecycle event, audit row and global reference-data outbox event.
- A valid `REGISTERED -> ISSUED` transition appends all three records and retains the reserved `system` / `reference-data` routing scope.
- An invalid transition and a registrant attempting to approve their own release produce no side effects.
- A forced outbox failure rolls back the preceding lifecycle and audit inserts.
- Two concurrent attempts to issue the same release serialize on the release-row lock; exactly one advances the lifecycle.

## Execution

Run from the repository root:

```bash
./mvnw -pl accounting/numou-accounting-adapter -am -Dtest=PostgresStandardPublicationUnitOfWorkTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Docker must be available to Testcontainers. This test uses the adapter's real JDBC unit of work, not a mocked repository or in-memory substitute.

The test provisions a focused schema rather than replaying the entire accounting migration history. A separate migration-chain test should validate the complete Flyway history before production rollout.
