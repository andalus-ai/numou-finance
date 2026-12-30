# Payment M14 — PostgreSQL HTTP Integration

## Scope

M14 exercises the versioned payment REST API against the real PostgreSQL application adapter and the production Flyway migrations. The tests run through Quarkus HTTP/CDI rather than invoking the resource directly.

Coverage added:

- Tenant-scoped payment creation and idempotent replay over HTTP.
- A semantic request change under the same idempotency key returns HTTP 409.
- The same idempotency key can be used independently by two verified tenant contexts.
- A tenant cannot retrieve another tenant's payment (HTTP 404 within the authorized tenant scope).
- A tenant assertion that differs from the verified context is rejected (HTTP 403).
- Refund creation and replay are idempotent; semantic key reuse conflicts (HTTP 409).
- PostgreSQL 16 is started by Testcontainers and the adapter's Flyway migrations are applied at Quarkus startup.

## Test identity boundary

The REST module uses a test-source-only CDI alternative, `PaymentTestPrincipalContext`, to provide a trusted principal context for HTTP tests. The test harness supplies `X-Test-Verified-Tenant`; production code does not recognize this header, and the fixture is not packaged in the runtime artifact.

The tests deliberately disable the production `RequestSecurityFilter` prefix in the REST module's test configuration so they can isolate the payment host boundary and persistence composition. This is not an OIDC/JWT authentication test and does not replace the Numou Security adapter's own authentication/filter tests.

## Acceptance limits

- Run the REST module's Quarkus/Testcontainers suite in CI with Docker available.
- The repository-wide Finance build is currently blocked in `numou-accounting-application` test compilation: two anonymous `JournalEntryRepository` test doubles do not implement the newly required `findAll(TenantRef, LedgerId)` method. This is outside the payment module and is recorded as a separate build blocker.
- OIDC/JWT-to-`RequestSecurityFilter`-to-`CurrentPrincipalContextAdapter` end-to-end verification remains a separate security-host integration gate.
- No payment provider execution, settlement, or live-money readiness is claimed by this milestone.

## Runtime boundary

The production composition remains:

`PaymentV1Resource` → `PaymentApplicationPort` → `PostgresPaymentApplicationAdapter` → `PaymentTenantAuthorizationPort` → `NumouSecurityPaymentTenantAuthorizationAdapter` → `CurrentPrincipalContextPort`.

The client-supplied `X-Tenant-Id` is only an assertion and is compared against the trusted context; it is never used to construct the principal.
