# Tax Ownership Audit — M1.4

**Status:** Inventory and boundary decision; migration deferred pending consumer and persistence evidence.  
**Baseline:** `main` at `5f5763908828ab31974a920018e239a5acc8f825`.

## 1. Executive finding

The repository has two tax implementations with overlapping responsibility:

- `tax/numou-tax-core` is the strongest candidate for the authoritative tax policy and calculation domain.
- `tax/numou-tax` is a Quarkus tax service with persistence, HTTP resources, payment/report workflows and a second calculation implementation.
- `accounting/accounting-capabilities/numou-accounting-tax` currently models tax transactions and returns, while `accounting/numou-accounting-application/.../TaxService` calculates tax amounts and compiles/files returns in memory.

The Accounting Tax implementation is therefore not yet limited to accounting classification and ledger mapping. Its application service performs tax arithmetic and return lifecycle orchestration. Do not delete or move these classes until consumers, persisted data and API compatibility are inventoried.

## 2. Observed source ownership

| Area | Observed implementation | Boundary assessment |
|---|---|---|
| Tax policy and rate | `tax/numou-tax-core/.../TaxPolicy`, `TaxRate`, `TaxDeterminationService` | Tax-owned policy and effective-dated rules |
| Line-level determination/calculation | `DefaultTaxEngine`, `TaxCalculationRequest`, `TaxCalculationResult`, `TaxLineResult` | Tax-owned calculation; uses Foundation Money/Currency and rounding policy |
| Tax runtime/persistence | `tax/numou-tax` entities `Company`, `TaxConfiguration`, `TaxCalculation`, `TaxPayment`, `TaxReport`; services and REST resources | Tax application/runtime concerns; inspect data/API compatibility before consolidation |
| Accounting tax model | `TaxKind`, `TaxDirection`, `TaxTransaction`, `TaxReturn` under `numou-accounting-tax` | Current records carry tax facts and filing state, not ledger account classification or posting mapping |
| Accounting tax application | `TaxService.computeAndRecord`, `compileReturn`, `fileReturn` | Duplicates calculation and tax-return responsibilities; in-memory collections are not durable accounting evidence |
| Ledger | Accounting Domain and posting/application boundary | Accounting owns journal creation, posting, reversals and ledger integrity |

## 3. Concrete duplication and correctness risks

1. `TaxService.computeAndRecord` calculates `baseAmount * ratePct / 100` independently of the Tax policy/determination engine. This bypasses effective dates, policy versions, treatment categories, tax-inclusive handling, per-line evidence and the configured rounding policy.
2. `TaxService.compileReturn` filters by tax kind, direction and jurisdiction but does not filter transactions by the supplied `period`. The resulting return totals can therefore include transactions outside the requested period.
3. Accounting Tax's `TaxTransaction` stores a rate and calculated tax amount, but has no tax policy ID/version or calculation-result reference. It cannot establish which governed Tax decision produced the amount.
4. Accounting Tax's `TaxReturn` performs output/input netting and filing-state transitions. Jurisdictional return rules and filing lifecycle should be owned by Tax; Accounting should provide accounting balances/reconciliation inputs through explicit references.
5. Standalone `TaxCalculatorService` has a separate corporate-tax calculation path using persisted `TaxConfiguration`, hard-coded jurisdiction/business-field branches and date-based penalty/interest formulas. It does not delegate to `numou-tax-core.DefaultTaxEngine`. This is an internal duplication inside the Tax capability itself, not a reason to make Accounting the owner.
6. The standalone runtime contains company/NPWP identity-like fields. Legal entity identity and registration master data should ultimately be sourced from the Identity/Organization capability; Tax should retain stable references and jurisdictional registration facts it owns.

These are source observations, not assertions that the runtime is production-ready or that persisted records are actively used by external consumers.

## 4. POM and platform inventory

- Root reactor `pom.xml` includes `tax`.
- `tax/pom.xml` aggregates `numou-tax-core` and `numou-tax`.
- `numou-tax-core` depends on `numou-foundation` and Quarkus Arc; it does not depend on Accounting.
- `numou-tax` depends on `numou-tax-core`.
- `accounting/accounting-capabilities/pom.xml` registers `numou-accounting-tax`.
- `numou-accounting-application` depends on `numou-accounting-tax`; this is the visible application consumer in the reactor.
- `numou-accounting-tax` has only a JUnit test dependency in its POM; no Tax engine contract dependency is declared.
- `tax/numou-tax/pom.xml` overrides Quarkus to 3.24.2 while root Finance declares 4.0.2. This is a verified platform-alignment gap; resolve it in the Quarkus 4 alignment work, not by mixing it into a boundary-only migration.

Repository code search did not return additional consumer matches for the Accounting Tax artifact or Tax package. Treat that as an incomplete search signal, not proof that no downstream consumers exist. Inspect published Maven usage, other repositories, API clients and deployed schemas before changing public coordinates or data.

## 5. Target ownership and contract

**Tax owns**
- jurisdiction and tax-type policy;
- tax treatment, rates, effective dates and policy versioning;
- determination and calculation, including inclusive/exclusive logic and line-level evidence;
- tax obligations, tax payment allocation/status where jurisdictionally relevant;
- return preparation, filing and jurisdiction-specific compliance workflow;
- reproducible calculation snapshots with policy/version, taxable basis, source references, currency and rounding evidence.

**Accounting Tax owns**
- mapping a Tax result/obligation reference to ledger accounts and accounting dimensions;
- classification of input/output tax, recoverable/non-recoverable tax and tax control accounts for accounting purposes;
- accounting-period reconciliation of tax control accounts against Tax-provided obligation/return summaries;
- producing journal commands through Accounting posting contracts, with idempotency and source references.

**Accounting core owns**
- journal validation, balanced posting, fiscal periods, reversals, close and ledger integrity.

Accounting Tax must not recalculate tax rates, redetermine jurisdictional policy, or become the authority for tax return filing. It should consume an immutable, versioned Tax calculation/obligation result.

A future integration contract should include at least: tenant and legal-entity references; jurisdiction; tax type; source document/event reference and revision; calculation/obligation ID; policy ID/version; effective date/period; taxable basis and tax amount; currency; rounding policy; line-level breakdown; status; schema version; idempotency key; correlation/causation metadata.

## 6. Safe migration sequence

1. Define a stable Tax application contract around the existing core engine; do not expose persistence entities as cross-capability contracts.
2. Inventory Tax runtime endpoints, database tables/migrations, deployed versions and external consumers. Determine whether legacy corporate-tax calculations can be adapted to the core engine without changing legal semantics.
3. Add a Tax result reference and policy/version evidence to the Accounting integration contract; keep compatibility constructors/adapters while consumers migrate.
4. Move calculation and return preparation out of Accounting's `TaxService` into Tax-owned application use cases. Accounting consumes returned accounting facts and performs account mapping/reconciliation/posting only.
5. Replace Accounting Tax's in-memory transaction/return collections with accounting integration records or projections only where needed; do not move Tax-owned filing state into Accounting.
6. Add period-boundary, policy-version, rounding, inclusive/exclusive, idempotency, tenant isolation and reconciliation tests.
7. Deprecate obsolete APIs and artifact types only after downstream usage and persisted-data migration are proven.

## 7. Explicit non-goals for this audit

- No package moves, module deletion, artifact-coordinate changes, database schema changes or API removals.
- No new tax rates, Indonesian tax-law assumptions or legal interpretation.
- No claims of production persistence or external consumer absence based solely on the current source tree.
- No Quarkus version change in this boundary-only change.

## 8. Verification status

This change is documentation-only. Maven compilation/tests and downstream consumer verification have not been run. The findings above are based on the current source and POM inventory; CI and consumer evidence are still required before implementation migration.
