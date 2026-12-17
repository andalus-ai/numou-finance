# Ledger resource authorization integration

## Status

Integration readiness and implementation contract. This change does not enable journal reads or claim that the Security SPI dependencies are available in a published artifact.

## Source audit

The Finance repository already has the correct persistence boundary:

- `JournalEntryRepository` has tenant-and-ledger-scoped `findAll(tenant, ledger)` and `findById(tenant, ledger, id)` methods.
- `PostgresJournalEntryRepository` implements both using SQL predicates on `tenant_id` and `ledger_id`.
- Its legacy unscoped methods deliberately fail.
- `JournalEntryResource` still invokes those unscoped methods, so its production read path is unusable but does not silently broaden the PostgreSQL query.
- `RequestContextApProvider` reads verified tenant and actor strings from Foundation's `RequestContextHolder`; it cannot provide a typed Security principal or ledger authorization.
- `AccountingScopeProvider` is only a contract. It requires a trusted complete scope but there is no proven runtime implementation to resolve company, ledger and fiscal period with authorization.

Do not replace the failing unscoped calls with an in-memory filter over `findAll()`. The PostgreSQL adapter intentionally disables that path and filtering after loading data is not a safe persistence boundary.

## Cross-capability ownership

- Finance owns the `accounting-ledger` resource and its resolution under tenant scope.
- Security owns authentication context, RBAC/ABAC decisions, and resource-instance authorization enforcement.
- Foundation owns neutral tenant/request context primitives.
- Physical `numou-access-control` is unrelated and must not be used for Finance application permissions.

Finance must contribute `accounting-ledger` metadata through Security's public resource registration SPI, with owner `finance` and `instanceScopeRequired=true`. Security must not hard-code Finance resource types or query Finance tables.

## Required Security public contracts

The Finance runtime integration is gated on these Security contracts being merged, released and available as compatible Maven artifacts:

1. `VerifiedPrincipalContext` and `CurrentPrincipalContextPort`: typed principal plus verified Foundation tenant. Finance must not reconstruct a principal from `RequestContextHolder.actor()`, JWT claims, headers or usernames.
2. `ResourceTypeDefinition`, `ResourceTypeDefinitionProvider`, and `ResourceTypeRegistryPort`: capability-owned registration and lookup.
3. `AuthorizationServicePort` and the resource policy implementation: instance-level authorization for the selected ledger, with fail-closed behavior when policy is unavailable.

At audit time, the verified-principal contract is on Security PR #54, instance-level fail-closed enforcement is on Security PR #55, and resource-type registration is on Security PR #57 (stacked on #55). These are draft/unmerged changes. Do not add a Finance dependency on unpublished classes or rely on a local snapshot that is not part of the supported release graph.

## Journal read contract

The eventual adapter must resolve an explicit ledger selector only after obtaining the verified principal context:

1. Require `CurrentPrincipalContextPort.require()`; absent context is unauthorized.
2. Use the context's verified tenant as the sole tenant source.
3. Require an explicit ledger selector; never default to `LedgerId.primary()`.
4. Resolve the ledger within the verified tenant using a Finance-owned ledger lookup port. A caller-provided ledger ID is a selector, not proof of access.
5. Construct an instance-level Security request for resource type `accounting-ledger`, selected ledger ID and read action. Security must make the decision; Finance must not interpret roles or tenant membership as ledger permission.
6. Only after allow, call `findAll(tenant, ledger)` or `findById(tenant, ledger, journalId)`.
7. For an absent, foreign-tenant or unauthorized ledger, use a non-disclosing response. Detail reads outside the authorized scope return the same not-found response as unknown journal IDs.
8. Apply the same resolved scope to report, export, search, and any alternate journal read path.

The list endpoint must be scoped to one explicitly authorized ledger. Do not assume a type-level collection allow means all ledgers in the tenant are readable. If product requirements later allow multiple ledgers, define a separate authorized-ledger-set query contract; do not fetch every ledger and filter in memory.

## Runtime adapter boundaries

The Finance adapter should contain:
- a Finance-owned `ResourceTypeDefinitionProvider` registering `accounting-ledger`;
- a ledger resolver that proves the selected ledger belongs to the verified tenant;
- a journal read-scope resolver that combines the verified principal, tenant, selected ledger and Security decision;
- REST resource changes that use only scoped repository overloads.

The application/domain layers must not depend on Quarkus REST, Security adapter internals, or Security persistence. Keep Security dependencies limited to its published SPI/domain artifacts. Do not add Security runtime/application implementation dependencies to Finance.

No default implementation may infer ledger authorization from:
- tenant membership;
- roles or permissions copied into a request DTO;
- the `actor` display string;
- a tenant or ledger header without Security verification;
- an implicit primary ledger;
- the existence of a journal record.

## Acceptance tests

### Context and selector
- Missing verified principal context is rejected before any ledger/repository lookup.
- Verified tenant is used; request tenant values are ignored/rejected.
- Missing ledger selector is rejected; no primary-ledger fallback exists.
- A ledger selector for another tenant is not disclosed and is rejected before journal reads.

### Authorization
- Type-level RBAC alone cannot authorize a specific ledger.
- A ledger read is allowed only when the configured Security resource policy allows the concrete `accounting-ledger` instance.
- Missing Security resource policy denies the read.
- Tenant membership and role labels alone do not grant ledger access.
- Finance does not recursively call Security's `AuthorizationServicePort` from its implementation of Security's `ResourceAuthorizationPort`.

### Persistence
- List always calls `findAll(tenant, ledger)`.
- Detail always calls `findById(tenant, ledger, journalId)`.
- Cross-tenant and cross-ledger IDs are indistinguishable from missing IDs.
- PostgreSQL SQL retains both tenant and ledger predicates.
- No unscoped repository method is re-enabled and no all-tenant result is filtered in memory.

### Integration/release
- Finance's provider is discovered by Security's startup registry and duplicate resource type registration fails startup.
- Finance and Security SPI versions are aligned through a published BOM/release; no private package dependency.
- Root Finance Maven reactor and a clean consumer build pass.

## Implementation gate

Do not change `JournalEntryResource` until Security's typed principal context, resource registration SPI and an actual ledger resource policy are available in the supported dependency graph. The Security SPI contracts alone do not implement a ledger access policy; a concrete policy store/evaluator and its tenant isolation tests are also required.

This gate is intentional: returning a denial or leaving the endpoint unavailable is safer than manufacturing an authorization decision from incomplete context.
