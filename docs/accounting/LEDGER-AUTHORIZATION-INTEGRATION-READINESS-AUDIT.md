# Ledger authorization integration readiness audit

## Decision

Do not wire `accounting-ledger` to the Security resource registry or expose the journal read endpoints as ledger-authorized until the Security SPI and enforcement prerequisites are merged, published, and consumed by the Finance adapter.

Finance owns ledger identity, lifecycle, tenant/ledger resolution, and query scoping. Security owns principal authorization decisions. The Finance adapter is the integration point. A caller-supplied ledger ID is a selector, not evidence of permission.

## Current Finance source findings

### 1. Journal REST reads bypass the scoped repository contract

`JournalEntryResource.listEntries()` calls `journalEntryRepository.findAll()`; `getEntry()` calls `findById(id)`. Both are unscoped.

The PostgreSQL adapter deliberately rejects these unscoped methods, so the current production REST read path fails closed operationally, but is unusable. Do not re-enable unscoped SQL to make it work.

The repository interface already exposes tenant/ledger overloads, but its default implementations call the unscoped methods and filter in memory. This is not an acceptable production isolation guarantee: it can load data outside the caller's authorized scope before filtering, and it makes safety depend on adapter overrides.

Required change:
- Make tenant/ledger-scoped reads the required application contract.
- Keep legacy unscoped methods deprecated only during migration, then remove after caller inventory.
- Do not provide a default implementation that obtains an unscoped collection and filters it.
- Require every production adapter to push tenant and ledger predicates into its query.
- Apply identical scope rules to reports, exports, search, count, pagination, and any alternate read model.

### 2. Existing request context is insufficient for resource authorization

`RequestContextApProvider` bridges Foundation `RequestContextHolder` into the AP request context. It verifies tenant and actor strings, but it does not provide a typed Security `Principal` or an authorization decision for a ledger.

Do not reconstruct a Security principal from the actor string, username, JWT claims, request headers, or query parameters.

The Security S1 proposal adds a typed `CurrentPrincipalContextPort` exposing a verified principal and verified tenant. Finance should consume that public SPI only from its adapter/runtime composition. It must not depend on Security adapter internals or duplicate token parsing.

### 3. Finance has no direct Security SPI dependency today

The current `numou-accounting-adapter` POM depends on Accounting modules and Foundation adapter, but does not declare `numou-security-spi`. The Finance root aggregator also does not establish a Security dependency.

Do not add a speculative dependency on an unpublished snapshot or copy Security classes into Finance. First merge and publish the Security SPI artifact, align its version with the Numou platform/BOM, then add the dependency only to the Finance adapter (not Accounting domain/application).

## Security prerequisite audit

The current Security S3 proposal provides:
- `ResourceTypeDefinition(resourceType, ownerCapability, instanceScopeRequired)`;
- `ResourceTypeDefinitionProvider` for trusted capability wiring;
- `ResourceTypeRegistryPort` for read-only lookup;
- registry aggregation and duplicate declaration rejection.

However, the current S3 `DefaultAuthorizationService` constructor permits `resourceTypeRegistry` to be null. For collection requests, a null registry makes `registeredCollectionRequiresScope` false; therefore an RBAC-allowed request can retain legacy collection behavior even though the deployment has failed to load the registry.

This conflicts with the security requirement that Finance must not accidentally run without the ledger registration. Before Finance runtime integration:
- make registry availability mandatory for deployments that enable registered resource-type enforcement, or introduce an explicit deployment mode that fails startup when protected resource types are expected but the registry is absent;
- ensure the Finance runtime's registration provider is discoverable and included in the same CDI application wiring as Security's registry;
- test startup failure when the Finance provider is missing or ambiguous;
- ensure a registered `accounting-ledger` collection request cannot fall back to RBAC if either registry or resource evaluator is unavailable.

The unregistered-type compatibility behavior must be an explicit migration policy, not an accidental consequence of a missing registry bean.

## Target Finance integration

### Resource registration

Implement in `numou-accounting-adapter` (or a dedicated Finance runtime integration module if the deployment composition proves that cleaner):
- Finance-owned `ResourceTypeDefinitionProvider`;
- one declaration: resource type `accounting-ledger`, owner `finance`, `instanceScopeRequired=true`;
- no registration in Accounting domain/application and no Finance catalog hard-coded in Security.

The provider must be loaded by trusted CDI/runtime wiring. It must not be configurable through tenant settings, user input, HTTP endpoints, or database rows.

### Principal and authorization flow

For each journal read:
1. Obtain typed verified principal + verified tenant from Security's current-principal SPI.
2. Require the selected ledger identifier explicitly; never default to a primary ledger.
3. Resolve that ledger using a tenant-qualified Finance repository/service. A ledger from another tenant must be indistinguishable from a missing ledger.
4. Build the Security authorization request using the verified principal, verified tenant, action, resource type `accounting-ledger`, and resolved ledger identity.
5. Require an allow decision from Security's resource policy. Type-level RBAC alone is insufficient.
6. Pass the verified tenant and authorized ledger scope into the journal repository query.
7. Return only data from that exact scope. Do not authorize a ledger and then execute an unscoped query.

Collection list endpoints must define whether they mean one explicitly selected ledger or a policy-authorized set of ledgers. Do not treat a generic `accounting-ledger.read` RBAC grant as permission to enumerate every ledger in a tenant.

### Endpoint coverage

The same authorization and data-scope boundary must cover:
- journal list and detail;
- trial balance and general ledger reports;
- financial statements and consolidation reads where applicable;
- exports/downloads;
- search, counts, pagination and background/report jobs.

Posting, approval, reversal and other mutations need action-specific authorization. This read integration must not be treated as sufficient authorization for write commands.

## Required test matrix

### Security/runtime composition
- Finance registration provider is discovered exactly once.
- Missing provider or missing required registry fails the Finance protected runtime at startup.
- Duplicate/conflicting resource type declarations fail startup.
- `accounting-ledger` collection requests require the resource evaluator.
- Missing resource evaluator denies; no RBAC fallback.
- Principal/tenant values come only from verified Security context.

### Finance resource resolution and reads
- Missing verified principal or tenant denies before repository access.
- Missing ledger selector denies; no implicit primary ledger.
- Cross-tenant ledger IDs return the same external result as nonexistent IDs.
- A principal with tenant-level RBAC but no ledger instance grant cannot read that ledger.
- Authorized ledger A cannot read ledger B.
- List, detail, report, export, count and pagination all apply tenant + authorized ledger predicates in SQL.
- The resource is resolved and authorized before data retrieval; no unscoped prefetch/filter.
- Tests cover both PostgreSQL and in-memory adapters without weakening the production contract.

## Delivery sequence

1. Fix and merge Security S3 registry fail-closed composition semantics.
2. Merge/publish Security S1 verified-principal SPI and S3 resource-type registry SPI (plus the S2 instance authorization prerequisite).
3. Add Finance adapter dependency on the published Security SPI through the platform/BOM version alignment.
4. Implement Finance registration provider and resource authorization adapter.
5. Replace journal REST unscoped reads with explicit verified tenant/ledger selection and authorization.
6. Extend the same boundary to reports/exports and mutations in separate action-specific slices.
7. Run Finance reactor tests, PostgreSQL Testcontainers tests, Security integration tests and cross-capability contract tests.

## Non-goals

- No Security implementation classes or database tables copied into Finance.
- No dependency from Accounting domain/application to Security adapter/runtime.
- No ledger authorization inferred from tenant membership, group membership, role name, actor string, or ledger ID possession.
- No direct Finance writes to Security persistence.
- No use of physical `numou-access-control` for application ledger permissions.
- No enabling unscoped journal repository methods to work around missing request context.

## Verification status

This is a source-backed integration audit and sequencing decision. No Java runtime changes or Maven tests are included in this milestone. The Security S1/S2/S3 work remains a prerequisite until merged and published.
