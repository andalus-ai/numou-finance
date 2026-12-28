# Finance Boundary Decisions — M1

**Status:** Architecture decisions for the extracted Finance repository  
**Scope:** Shared Money, Accounting, Islamic Finance, Treasury, Tax and Document integration  
**Rule:** These decisions define ownership and dependency direction. They do not claim production completeness; implementation acceptance still requires code, migration, tests and release evidence.

## 1. Shared Money and currency

- Numou Core/Foundation remains the sole owner of the neutral Money primitive.
- Finance must not introduce a competing Money type or silently wrap Money with incompatible arithmetic semantics.
- Finance may own finance-specific currency metadata, FX quotes, exchange-rate policy, valuation and revaluation workflows where these are not neutral platform primitives.
- Every persisted monetary value must retain currency identity, scale, rounding policy and the applicable effective time.
- Cross-currency calculations must make the rate source, rate timestamp, conversion direction and rounding stage explicit.
- Amounts from different currencies must never be added or compared as if they were the same unit.

## 2. Accounting core

Accounting is the owner of:
- chart of accounts and account classifications;
- ledgers, journal entries and journal lines;
- posting rules and posting validation;
- fiscal calendars, periods and close controls;
- accounting adjustments, reversals and correction history;
- trial balance and accounting-ledger projections;
- financial statement assembly and consolidation accounting.

Accounting is not the owner of source-domain facts. Commerce owns orders and sales facts; Supply Chain owns procurement and inventory facts; Logistics owns shipment facts; Workforce owns employment and payroll source facts. Accounting accepts stable source references and records their accounting consequences.

Posted journal entries are immutable. Corrections must create linked reversal or adjustment records. Posting must balance per ledger and currency. An application service may orchestrate posting, but it must not make an external source module's database the accounting system of record.

## 3. Islamic Finance and Syirkah

The repository currently contains a dedicated `numou-accounting-islamic` capability module with Islamic contract and Syirkah domain types. Preserve that capability boundary.

- Syirkah-specific agreement/akad terms, profit/loss allocation and immutable calculation snapshots are being consolidated into the separate `numou-syirkah` capability. The current `numou-accounting-islamic` Syirkah types are transitional source material, not a second permanent owner.
- Accounting remains the owner of general-ledger accounts, journal posting, fiscal periods and financial statements.
- `numou-syirkah` requests accounting effects through stable Finance Accounting application contracts; it must not implement a parallel general ledger or payment rail.
- Conventional accounting must not depend on Islamic-specific implementation classes.
- Shared generic accounting primitives may be consumed by Islamic Finance, but Islamic-specific policies must not leak into the neutral ledger model.
- Contract versions, effective dates, calculation inputs, rounding decisions, approvals and distribution settlements must remain reproducible and auditable.
- A sharia policy or interpretation must be explicitly versioned/configured; do not hard-code one interpretation as a universal rule.

The existing location under `accounting/accounting-capabilities/numou-accounting-islamic` is transitional packaging, not permission for conventional Accounting Domain code to depend on Islamic-specific implementation. **Current source inspection (2026-12-28):** `accounting/numou-accounting-domain/pom.xml` declares Foundation and Accounting Multitenancy dependencies, but no Islamic Finance dependency. The Islamic Finance module depends on Foundation and Accounting Domain, which is the intended domain dependency direction. A separate concrete gap was found in `syirkah/numou-syirkah-adapter`: `BusinessResultBridge` imports `SyirkahBusinessResult` from `numou-accounting-islamic`, while the adapter POM did not declare that artifact. The adapter must declare this direct dependency because it is the composition seam that consumes the Islamic Finance result contract. Do not add Islamic dependencies to Accounting Domain. The adapter dependency is being corrected in the Syirkah integration branch; verify the complete reactor and tests before accepting it.

## 4. Treasury versus Accounting Treasury

The repository has two distinct implementation areas, but they do not model the same capability:
- `accounting/numou-accounting-treasury`: enterprise treasury operations (bank accounts, cash positions, payment batches, liquidity, FX, cash pools, netting, debt and investments). This is currently placed under Accounting even though its operational ownership belongs to Treasury.
- `common/treasury/numou-treasury-*`: cashier/register drawer sessions, cash movements and Z-reports. This is Cash Drawer / Till Management, not enterprise Treasury. Its eventual home must be decided with POS/Commerce consumers.

Adopt this ownership split:

| Concern | Owner |
|---|---|
| Bank accounts, cash positions, liquidity forecast, cash pools, netting, debt/investment operations | Treasury |
| Bank connectivity and provider-specific credentials/adapters | Treasury infrastructure adapters |
| Payment batch execution coordination | Payment/Treasury through explicit contracts, depending on the lifecycle |
| Ledger accounts, journal posting and period controls | Accounting |
| Mapping treasury movements to ledger entries | Accounting integration adapter/application use case |
| Accounting reconciliation view of bank movements | Accounting consumes Treasury/Bank statement references; Treasury retains bank movement ownership |

Do not immediately delete or rename either module. First map every public type, service, test and consumer in both trees. Migrate enterprise treasury operations out of the Accounting package into Treasury and retain only Accounting-facing ports, mapping policies or posting adapters in Accounting. Keep cash-drawer/till sessions separate; decide their home with POS/Commerce consumers rather than merging them into enterprise Treasury. Preserve artifact compatibility through a staged deprecation if published consumers exist.

## 5. Tax versus Accounting Tax

The repository contains:
- `tax/numou-tax-core` and `tax/numou-tax`, including tax calculation and tax-policy domain types;
- `accounting/accounting-capabilities/numou-accounting-tax`, including tax transaction/return concepts.

Adopt this split:

| Concern | Owner |
|---|---|
| Jurisdiction, tax categories/rates, determination, calculation and tax obligations | Tax |
| Tax return preparation and filing lifecycle | Tax, subject to jurisdiction-specific compliance contracts |
| Tax transaction accounting classification and ledger mapping | Accounting Tax integration |
| Tax journal creation and posting | Accounting |
| Legal entity identity and registration master | Identity/Organization capability; Tax stores stable references |

Tax must expose versioned calculation/obligation results with jurisdiction, effective period, policy version, taxable basis, line-level result, currency and rounding evidence. Accounting Tax must consume these results and map them to accounting entries; it must not create a second tax calculation engine.

The current `numou-tax` POM declares a Quarkus 3.24.2 platform override while the root Finance POM declares Quarkus 4.0.2. Treat this as a migration inconsistency to resolve in the Quarkus alignment milestone; do not silently change the platform version as part of a boundary-only documentation change.

## 6. Document integration

Accounting Application currently declares a dependency on `numou-document`. Document remains a separate capability and owns document storage, identity, lifecycle and content metadata.

Accounting may depend on stable Document application contracts for attaching or retrieving supporting evidence, but:
- accounting aggregates must not embed Document persistence entities;
- Document must not depend on Accounting internals;
- the integration must use stable document references and authorization checks;
- document availability must not change the immutability of already-posted accounting records;
- published artifact availability and version compatibility must be verified by CI before claiming the dependency is resolved.

If a Document artifact is not available in the Finance build environment, keep the dependency-resolution issue visible; do not replace it with copied classes or a local duplicate.

## 7. Dependency direction

Preferred direction:

```text
Numou Core/Foundation
  └── Money and neutral platform primitives

Finance capability domains
  ├── Accounting Domain
  ├── Treasury Domain
  ├── Tax Domain
  ├── Islamic Finance Domain
  └── other finance-owned domains

Finance application contracts
  ├── Accounting posting/ledger ports
  ├── Treasury operations ports
  ├── Tax determination/obligation ports
  └── document reference integration

Adapters and runtime composition
  ├── persistence
  ├── REST/messaging
  ├── provider/bank adapters
  └── cross-capability composition
```

Domain modules depend only on neutral domain primitives and other explicitly approved domain contracts. Framework, persistence, transport and provider dependencies stay at the edge. Cross-capability dependencies must be justified by an explicit public contract and must not create cycles.

## 8. M1 acceptance criteria

- [ ] Dependency graph for Accounting Domain, Islamic Finance, Multitenancy, Tax, Treasury and Document is recorded from actual POMs and source imports.
- [ ] No duplicate Money implementation exists in Finance.
- [ ] The existing Syirkah source models are reconciled and consolidated into the existing `numou-syirkah` target; Finance owns only general-ledger posting and payment execution contracts. Conventional Accounting Domain does not require Syirkah-specific implementation types. Any interim source bridge declares direct dependencies explicitly and is removed or relocated during extraction.
- [ ] Enterprise treasury aggregates have one authoritative owner; Accounting Treasury is limited to accounting integration. Cash-drawer/till sessions remain a distinct capability with an explicit owner.
- [ ] Tax calculation/policy has one authoritative owner; Accounting Tax is limited to accounting classification and posting integration.
- [ ] Document remains a separate capability with a versioned public integration contract.
- [ ] Quarkus platform versions are aligned or explicitly documented as a temporary migration exception.
- [ ] Unit and integration tests cover each changed boundary and backward compatibility.
- [ ] Root reactor, Finance BOM and consumer dependency resolution are verified in CI.

## 9. Deferred work

This milestone records and enforces architectural ownership. It intentionally does not move packages, delete modules, change published coordinates, alter database schemas or rewrite business behavior before the dependency and consumer inventory is complete.
