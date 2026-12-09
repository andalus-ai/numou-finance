# Finance Maven Module Inventory

**Baseline:** 2026-12-07  
**Source:** current Finance repository tree on the M2 audit branch.

## Reactor inventory

The repository contains 79 Maven POM files:

- 1 root aggregator.
- 13 nested aggregators / BOM POMs.
- 61 packaged Finance modules included in the root reactor.
- 4 intentionally parked modules.

The M2 audit script repeats this check in CI. It validates every declared module path, checks relative parent paths, detects duplicate packaged coordinates, verifies that same-release Finance BOM entries resolve to reactor artifacts, and rejects unexpected orphan POMs.

## Finance artifact families

| Capability family | Reactor source | BOM coverage |
|---|---|---|
| Accounting | `accounting/` | Core, AR/AP, consolidation, treasury integration, governance, adapters and accounting extensions |
| Billing | `billing/core/`, `billing/extensions/` | Core lifecycle, pricing, dunning and industry extensions |
| Payment | `payment/`, `payment/processor/` | API, core, gateway, methods, merchant, persistence, transport and provider processors |
| Wallet | `wallet/` | SPI, domain, application, in-memory adapter and PostgreSQL adapter |
| Syirkah | `syirkah/` | Domain, application, adapter and REST |
| Tax | `tax/` | Tax core and tax module |
| Subscription | `subscription/` | Subscription core |
| Treasury and currency | `common/` | Treasury domain/application/adapter and finance currency |

The Finance BOM manages the 61 packaged modules currently included in the reactor. This does not imply every artifact is a stable public API; consumers should prefer capability contracts and documented integration surfaces over implementation adapters.

## Parked modules

These POMs remain in source for migration work but are intentionally excluded from the root reactor and Finance BOM. They are allowlisted by the audit with explicit reasons.

| POM | Reason |
|---|---|
| `common/numou-finance-reporting` | Imports legacy `tech.kayys.billing.domain` types that do not match the current Billing domain API |
| `payment/numou-payment-fnb` | Imports legacy payment model, tenant and transaction APIs; its Java 25 compiler properties also exceed the JDK 21 repository baseline |
| `payment/numou-payment-util` | Imports legacy payment model, tenant and transaction APIs; its Java 25 compiler properties also exceed the JDK 21 repository baseline |
| `accounting/numou-accounting-local-integrations` | Depends on unpublished Project, Budget and Inventory application/adapter artifacts; retained as opt-in composition source until stable public contracts are available |

Do not add a parked module back to the reactor or BOM until its source imports, compiler baseline, tests and public contracts are migrated. For local cross-capability composition, publish and consume stable Project, Budget and Inventory contracts/adapters first; do not make their availability a mandatory Finance build input.

## Extraction gaps

### Budget

The former Finance BOM listed `numou-budget-domain`, `numou-budget-application`,
`numou-budget-spi`, and `numou-budget-adapter`, but no matching source
modules exist in this Finance repository or the current Core source tree.
Those coordinates were removed so consumers cannot resolve nonexistent
same-release artifacts.

Budget remains a Finance-owned capability in the target architecture. Its
source extraction and artifact publication are outstanding; restore these
coordinates only in the same change that adds and verifies the modules.

### Treasury naming

There are both `accounting/numou-accounting-treasury` and
`common/treasury/numou-treasury-*` modules. The former should remain an
Accounting-facing integration/capability only if it does not duplicate
Treasury domain ownership. Clarify the boundary before either module is
renamed or removed.

### Tax naming

The `numou-accounting-tax` extension and standalone `numou-tax*` modules
coexist. Keep accounting tax reporting/posting concerns separate from tax
policy and calculation; verify their contracts and persistence ownership
before consolidating anything.

## CI policy

Run:

```bash
python3 scripts/verify-finance-reactor.py
mvn -B -ntp -DskipTests=false verify
```

The Python audit uses only the standard library and runs before Maven
resolution. It does not replace compilation, unit tests, integration tests,
or a clean-room consumer build of the published BOM.
