# PSAK Registry Repository Adapters

The application-facing `AccountingStandardsRepository` port and PostgreSQL adapter provide the first persistence API over migration V20.

## Operations

- Register immutable release metadata with source provenance and digest.
- Query effective releases for a framework and reporting-period start.
- Append lifecycle events (the application service must validate transition order and authorize the actor).
- Save immutable report-basis snapshots.
- Read snapshots only with tenant, ledger and snapshot ID together.

## Security and correctness

The snapshot read requires all three scope identifiers. Callers must obtain tenant and ledger from verified accounting execution context; never trust request-supplied scope. This adapter does not expose unscoped reads.

The adapter intentionally does not publish standards or decide whether a lifecycle transition is valid. Those checks belong in the application service and governance authorization boundary. Database uniqueness and append-only triggers remain final persistence guards.

## Remaining work

The adapter does not yet write the normalized `reporting_basis_snapshot_standard` rows, reconstruct domain `ResolvedReportingBasis` objects, or calculate/verify SHA-256 digests. The application service must canonicalize payloads, verify the digest, and persist normalized standard references in the same transaction before this is used for issued reports. Add Testcontainers integration coverage before production enablement.
