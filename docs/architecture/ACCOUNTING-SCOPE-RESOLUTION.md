# Accounting Scope Resolution

## Decision

The canonical ownership tuple is `AccountingScope`:

- tenant
- company / legal entity
- ledger
- fiscal period

The value is an ownership boundary, not an authorization token. Application code must obtain it through `AccountingScopeProvider.requireScope()`, whose implementation is responsible for resolving a verified execution context and enforcing access to the selected company and ledger.

## What exists today

The source audit found several partial context mechanisms, but no complete resolver:

| Dimension | Existing source | Current limitation |
|---|---|---|
| Tenant | `AccountingTenantScopeProvider` and `RequestAccountingTenantScopeProvider` | Resolves only tenant; reads `TenantContext`. |
| Tenant + actor | `ApRequestContextProvider` and `RequestContextApProvider` | Verifies tenant and actor using `RequestContextHolder`; does not resolve company, ledger or period. |
| Ledger | `LedgerId`, tenant-owned `Ledger` aggregate | No application-level current-ledger resolver was found in the Accounting request context. |
| Fiscal period | `FiscalPeriodId`, `FiscalPeriod`, scoped repository methods | Repository requires tenant + ledger, but the request context does not resolve the selected period. |
| Company | AP scope currently carries a string `companyId` | No canonical `CompanyId`/company context provider was found in the Accounting domain tree. |

There are also two tenant context access paths (`TenantContext` and `RequestContextHolder`). They must be reconciled with the shared Foundation security context rather than extended into competing sources of truth.

## Required resolver behavior

An adapter implementing `AccountingScopeProvider` must:

1. Require a verified tenant and authenticated actor/principal.
2. Resolve the company/legal entity from an authorized server-side selection or an explicit job context.
3. Resolve the ledger and verify that it belongs to the selected tenant and company.
4. Resolve the fiscal period and verify that it belongs to the selected tenant and ledger and is valid for the operation.
5. Fail closed if any dimension is absent, inconsistent or unauthorized.
6. Never use `TenantRef.defaultTenant()`, `LedgerId.primary()`, a guessed company, or a date-only period guess as an authorization fallback.
7. Never accept the four ownership dimensions as trusted values from an invoice/payment request body.

The selected ledger or period may originate from a route/header only if the adapter resolves it against authoritative records and checks the authenticated principal's authorization. The raw client value itself is not proof of ownership.

## Why AR aggregate migration is not included yet

AR currently has no scope field on `CustomerInvoice` or `CustomerPayment`, and its repository ports use ID-only reads and unqualified writes. The PostgreSQL adapter also queries the V9 AR tables by ID alone.

Changing those contracts before a real resolver exists would either force callers to fabricate scope or introduce an insecure fallback. M1.3b therefore establishes the application boundary and records the missing context integration; the AR aggregate/repository migration follows only after the Foundation request context can supply and authorize all four dimensions.

## Next implementation gate

Before wiring a CDI implementation, inspect and extend the shared Foundation request-context/security pipeline so tenant, actor, company, ledger and fiscal period are represented consistently for both HTTP requests and background jobs. Then implement and test the resolver, including cross-tenant, cross-company and cross-ledger denial cases.
