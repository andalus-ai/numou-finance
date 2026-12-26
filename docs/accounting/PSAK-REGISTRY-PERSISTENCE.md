# PSAK Registry Persistence — Phase 2

**Status:** Database foundation; application persistence adapter and publication API remain follow-up work.

## Ownership and scope

The existing `numou-accounting-adapter` owns the PostgreSQL migration because it already owns the accounting schema and Flyway lifecycle. The existing `numou-accounting-compliance` capability owns standard semantics. This work adds no new ledger, accounting module, or tenant-owned copy of global standards.

## Data model

- `accounting_standard_release`: global, immutable metadata for one standard release. The source URI, source revision and metadata digest are mandatory provenance.
- `accounting_standard_alias`: append-only, date-effective identifier aliases. A replacement or renumbering is not silently treated as equivalent text.
- `accounting_standard_release_event`: append-only lifecycle events. Release metadata is never edited to change its publication state.
- `reporting_basis_snapshot`: immutable tenant/ledger-scoped evidence for the exact basis used by a report, including the registry revision, resolved payload and digest.
- `reporting_basis_snapshot_standard`: normalized selected-release references for querying and traceability.

## Invariants

1. Global standards catalogue data is not tenant-owned and is not part of the journal ledger.
2. Release metadata, aliases, lifecycle events and issued snapshots reject UPDATE and DELETE at the database boundary.
3. A correction is a new release or event, not an in-place edit.
4. Historical reports use the captured snapshot and digest; they must never be re-resolved against the latest registry.
5. Every release records provenance (source URI, source revision, actor and metadata hash). This migration does not seed an authoritative PSAK catalogue.
6. Every snapshot is scoped by tenant and ledger. Application services must obtain those values from authenticated server context, never from request-body fields.

## Deliberate limitations

This migration creates the persistence schema only. It does not yet implement JDBC repository ports, a controlled publication application service, authorization policy, migration execution evidence, an exhaustive authoritative PSAK/ISAK catalogue, or requirement-level compliance. The schema alone is not a compliance claim. Publication events must be validated against allowed state transitions in the application service before the repository is exposed.

## Next

Implement repository ports and PostgreSQL adapters, with integration tests for append-only behavior, scope isolation, lifecycle transitions, and byte-for-byte snapshot reproducibility. Then connect publication authorization and audit evidence to the existing accounting governance boundary.
