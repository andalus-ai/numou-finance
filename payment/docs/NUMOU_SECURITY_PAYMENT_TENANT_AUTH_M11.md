# Payment tenant authorization — M11

## Objective

Bind the existing PostgreSQL payment application adapter to Numou Security's verified tenant context without coupling Payment API/domain code to HTTP headers, tokens or a specific identity provider.

## Implemented

- Added `NumouSecurityPaymentTenantAuthorizationAdapter` in the PostgreSQL adapter module.
- The adapter consumes the public `CurrentPrincipalContextPort` from `numou-security-spi`.
- It fails closed when no verified request context is available.
- It parses the payment command's tenant scope as a UUID and requires equality with the `TenantId` established by Numou Security.
- It never reads headers, JWT claims, client actor identifiers or other request-supplied identity data.
- Added unit tests for matching tenant, mismatched tenant, missing verified context and malformed tenant identifiers.
- Updated the payment module's Quarkus BOM property to inherit `quarkus.platform.version` from the Finance root instead of pinning Quarkus 3.15.1.

## Composition contract

A deployed Quarkus host must include both:

1. `numou-payment-postgres-adapter`, which supplies the payment persistence adapter and this authorization implementation.
2. `numou-security-adapter`, which supplies the CDI implementation of `CurrentPrincipalContextPort` backed by the verified request context.

The Payment REST module is not wired to this application adapter in this milestone. Adding the dependency without also completing the authenticated REST composition would create an incomplete runtime. The existing `/api/payments` resource remains the legacy API and is not the versioned application contract.

## Security semantics

The command tenant is only a scope assertion. Authorization succeeds only when it matches the trusted tenant resolved by Numou Security. An absent context, malformed UUID or tenant mismatch fails closed.

This adapter deliberately does not grant platform-wide access or infer tenant authority from empty principal memberships. Service/workload identity and cross-tenant administrative operations require explicit policy at the host Security boundary and are not introduced here.

## Remaining M11 gates

- [x] Bind the payment tenant authorization port to Numou Security's verified context SPI.
- [x] Add tests for fail-closed and tenant mismatch behavior.
- [x] Remove the nested Quarkus 3.15.1 override in favor of the Finance root platform version.
- [ ] Add a versioned REST contract around `PaymentApplicationPort`.
- [ ] Compose the REST module with the PostgreSQL adapter and Security adapter.
- [ ] Add Quarkus integration tests with authenticated tenant context.
- [ ] Add end-to-end tests for HTTP idempotency and verified provider-event replay.

## Validation

Source and test changes are committed to the M11 branch. CI is the authoritative compile/test validation. No Maven execution or passing CI result is claimed here.
