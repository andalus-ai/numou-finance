# Maven Dependency and Extraction Audit

**Baseline:** Finance repository split from `andalus-ai/numu`, reviewed 2026-12-07.

## 1. Shared build-parent chain

Finance root currently inherits:

```text
tech.kayys.numou:numou-framework:0.1.0-SNAPSHOT
  └── tech.kayys.numou:numou-parent:0.1.0-SNAPSHOT
```

The current Core tree places these POMs at:

- `core/parent/pom.xml` — repository-neutral `numou-parent`.
- `core/pom.xml` — `numou-framework` aggregator, whose parent is `numou-parent`.

The older `core/framework/**` location referenced by the Core repository's
shared-parent validation and publish workflow is not present in the current
Core tree. Those Core workflows must be reconciled separately; Finance must
not depend on a path that no longer exists.

The Core POMs are currently at `0.1.0-SNAPSHOT`. A clean Finance CI runner
cannot resolve that snapshot from a remote repository unless Core has
published it. The observed M1 failure was exactly this missing parent POM,
before Maven could construct the Finance reactor.

### Temporary CI bootstrap

Until Core publishes a stable, independently consumable parent chain, Finance
CI checks out Core's current `main` and installs only the two POMs with
`mvn -N install`. It does not build Core's source modules and does not add
Core business/runtime dependencies to Finance.

This is a CI bootstrap, not the final release contract. Once Core publishes
versioned `numou-parent` and `numou-framework` artifacts to GitHub Packages,
Finance should consume a pinned release version from that package repository
and remove the cross-repository checkout.

## 2. Ownership and extraction boundaries

| Concern | Owning repository / boundary | Finance rule |
|---|---|---|
| Shared build conventions | Numou Core, `numou-parent` | Consume as build metadata only |
| Framework aggregator and shared platform BOM | Numou Core | Do not copy Core runtime modules into Finance |
| Money and shared foundation primitives | Numou Core/Foundation | Reuse published contracts; do not fork Money |
| Accounting and ledger | Numou Finance | Own journal, posting, periods, reporting and accounting policies |
| Payment | Numou Finance | Keep payment lifecycle distinct from ledger posting |
| Wallet | Numou Finance | Keep balances/holds distinct from payment orchestration |
| Billing and subscription finance | Numou Finance | Billing is not revenue recognition |
| Budget | Numou Finance | Retain Finance ownership; reconcile source extraction separately |
| Syirkah | Numou Finance | Preserve revision integrity, settlement idempotency and profit distribution |
| Tax | Numou Finance | Keep tax policy/calculation separate from accounting tax reporting |

## 3. BOM reconciliation status

The Finance BOM currently manages Budget artifacts, but no Budget source module
is present in the Finance repository tree reviewed for this baseline. The
entries are retained as an extraction gap, not treated as proof that those
artifacts are built or published by this repository.

Accounting BOM coordinates and module directories also need a generated
source-to-artifact inventory before removing or renaming entries. Do not delete
public coordinates merely to make the BOM look aligned; first identify
consumers and migration paths.

## 4. Verification sequence

1. Resolve the Core parent chain in a clean local Maven repository.
2. Build the Finance root reactor with tests enabled.
3. Compare every root aggregator module path with an existing POM.
4. Compare every Finance BOM coordinate with a real Finance-owned module or
   explicitly documented external artifact.
5. Trace every cross-capability dependency to a public contract; reject
   private persistence/entity coupling.
6. Replace the temporary Core checkout with a pinned published parent version
   only after a clean-room consumer test succeeds.
